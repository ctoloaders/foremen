package com.foremen.service.gdriveimport.writer;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.dao.DeliveryCategoryDao;
import com.foremen.dao.MeasurementUnitDao;
import com.foremen.dao.model.MaterialCategoryEntity;
import com.foremen.dao.model.MaterialEntity;
import com.foremen.dao.model.PositionKind;
import com.foremen.dao.model.PositionStatus;
import com.foremen.dao.model.SourcingPath;
import com.foremen.service.ProjectMaterialService;
import com.foremen.service.PurchasePositionService;
import com.foremen.service.PurchaseRequestService;
import com.foremen.service.gdriveimport.GdriveImportSectionCode;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel;
import com.foremen.service.gdriveimport.parse.ParseModel.DeliveryRow;
import com.foremen.service.gdriveimport.report.ReportCodes;
import com.foremen.service.gdriveimport.section.SectionContext;
import com.foremen.service.gdriveimport.section.SectionFailedException;
import com.foremen.service.gdriveimport.section.SectionWriter;
import com.foremen.service.gdriveimport.section.UnitOutcome;
import com.foremen.service.model.ProjectMaterialServiceExtendedModel;
import com.foremen.service.model.PurchasePositionServiceExtendedModel;
import com.foremen.service.model.PurchaseRequestServiceExtendedModel;

import jakarta.persistence.EntityManager;

/**
 * FOR-05-04b task 4.11 (Requirement 13) - the {@code DELIVERIES} section: {@code Harmonogram dostaw} becomes
 * purchase requests and purchase positions of the new project.
 *
 * <ul>
 *   <li>Rows with the same order name ({@code Zamówienie N} or the number {@code N}) form one purchase
 *       request; the delivery date, else the order date, is its expected delivery date, the first link of the
 *       order is its reference link (R13.2). Rows without an order name get no request.</li>
 *   <li>Every row is one position (R13.3): the product and model become a project material (the position has
 *       no name of its own), the quantity is the number read from the cell (the rest, such as {@code +zapas},
 *       goes to the note; no number leaves 1 and reports {@code deliveryQuantityUnparsed}), the net purchase
 *       price is the sheet net price or the 23 % gross price taken back to net, the sale price is the 8 % gross
 *       price taken back to net. Zero or negative prices are dropped. The shop link is kept as given in the
 *       material link; a link longer than the column is kept in the note (R13.5).</li>
 *   <li>The stage comes from {@link DeliveryStatusMap} (R13.4); an unknown text is planned and reported as
 *       {@code deliveryStatusUnknown}.</li>
 *   <li>Nothing is received into stock (R13.6): no goods receipt, shipment, shipment line or stock movement is
 *       created, and no status event is published; a delivered position only carries the stage and the
 *       ordered and accepted quantities.</li>
 * </ul>
 *
 * <p>All writes go through {@link PurchaseRequestService}, {@link ProjectMaterialService} and
 * {@link PurchasePositionService} (which check the import lock) inside the import's bypass scope. A row is one
 * unit and one transaction; the request of its order is created with its first row and reused afterwards.
 */
@Component
public class DeliveriesSectionWriter implements SectionWriter<DeliveriesSectionWriter.Plan> {

    public static final String SHEET = "Harmonogram dostaw";
    public static final String CHECKPOINT_POSITIONS = "positionsCreated";
    public static final String CHECKPOINT_REQUESTS = "requestsCreated";
    public static final String CHECKPOINT_STATUSES = "statusesRecognized";
    public static final String CHECKPOINT_QUANTITIES = "quantitiesParsed";

    /** Code of the placeholder catalogue entries that the imported materials hang on. */
    public static final String IMPORT_CATEGORY_CODE = "imported";
    public static final String IMPORT_MATERIAL_CODE = "imported_item";
    static final String DEFAULT_UNIT_CODE = "szt";

    private static final BigDecimal VAT_PURCHASE = new BigDecimal("1.23");
    private static final BigDecimal VAT_SALE = new BigDecimal("1.08");
    private static final int MAX_MODEL = 255;
    private static final int MAX_LINK = 1024;
    private static final int MAX_REQUEST_LINK = 1000;
    private static final int MAX_REFERENCE = 100;
    private static final int MAX_NOTES = 2000;
    private static final Pattern DIGITS = Pattern.compile("(\\d+)(?!.*\\d)");
    private static final DateTimeFormatter DOTTED = DateTimeFormatter.ofPattern("d.M.yyyy");

    /** One row to write. */
    public record Item(DeliveryRow row, String orderKey, DeliveryStatusMap.Mapped status, BigDecimal quantity,
                       boolean quantityParsed) {
    }

    /** What the first rows of an order say about its request. */
    public record OrderMeta(String reference, String link, LocalDate expectedDate, Long categoryId) {
    }

    /** Progress counters of the checkpoints, filled while the units are written. */
    public static final class Stats {
        final AtomicInteger positions = new AtomicInteger();
        final AtomicInteger requests = new AtomicInteger();
    }

    /**
     * @param items          the rows to write, in sheet order
     * @param orders         request data by order key (insertion order = first appearance)
     * @param requestIds     request id by order key, filled as the requests are created
     * @param categories     delivery category id by normalized code or name
     * @param importCategory placeholder material category id
     * @param importMaterial placeholder base material id
     * @param stats          counters of created records
     */
    public record Plan(List<Item> items, Map<String, OrderMeta> orders, Map<String, Long> requestIds,
                       Map<String, Long> categories, Long importCategory, Long importMaterial, Stats stats) {
    }

    private final PurchaseRequestService requestService;
    private final PurchasePositionService positionService;
    private final ProjectMaterialService materialService;
    private final MeasurementUnitDao unitDao;
    private final DeliveryCategoryDao deliveryCategoryDao;
    private final EntityManager entityManager;
    private final TransactionTemplate tx;

    public DeliveriesSectionWriter(PurchaseRequestService requestService, PurchasePositionService positionService,
                                   ProjectMaterialService materialService, MeasurementUnitDao unitDao,
                                   DeliveryCategoryDao deliveryCategoryDao, EntityManager entityManager,
                                   PlatformTransactionManager transactionManager) {
        this.requestService = requestService;
        this.positionService = positionService;
        this.materialService = materialService;
        this.unitDao = unitDao;
        this.deliveryCategoryDao = deliveryCategoryDao;
        this.entityManager = entityManager;
        this.tx = new TransactionTemplate(transactionManager);
    }

    @Override
    public GdriveImportSectionCode code() {
        return GdriveImportSectionCode.DELIVERIES;
    }

    // ------------------------------------------------------------------ parse

    @Override
    public Plan parse(SectionContext context) {
        var result = context.parseOwn(ParseGroup.DOSTAW);
        if (result == null || !result.ok() || result.data() == null) {
            throw new SectionFailedException("error.gdriveImport.parseFailed");
        }
        ParseModel.DostawData data = result.dataAs(ParseModel.DostawData.class);
        Map<String, Long> categories = categoryIndex();

        List<Item> items = new ArrayList<>();
        Map<String, OrderMeta> orders = new LinkedHashMap<>();
        for (DeliveryRow row : data.rows()) {
            if (isBlank(row.product()) && isBlank(row.model())) {
                continue;
            }
            int rowNo = row.row() == null ? 0 : row.row();
            DeliveryStatusMap.Mapped status = DeliveryStatusMap.map(row.status());
            if (!status.recognized()) {
                context.report().entry(ReportCodes.DELIVERY_STATUS_UNKNOWN, SHEET, rowNo,
                        Map.of("status", row.status()));
            }
            boolean parsed = row.qty() != null && row.qty().signum() > 0;
            if (!parsed) {
                Map<String, Object> params = new LinkedHashMap<>();
                params.put("qtyRaw", row.qtyRaw());
                context.report().entry(ReportCodes.DELIVERY_QUANTITY_UNPARSED, SHEET, rowNo, params);
            }
            BigDecimal quantity = parsed ? row.qty().setScale(3, RoundingMode.HALF_UP) : BigDecimal.ONE;
            String key = orderKey(row.orderRef());
            if (key != null) {
                orders.merge(key, meta(row, categories), DeliveriesSectionWriter::mergeMeta);
            }
            items.add(new Item(row, key, status, quantity, parsed));
        }
        Long category = null;
        Long material = null;
        if (!items.isEmpty()) {
            Long[] ids = tx.execute(s -> importCatalogue());
            category = ids[0];
            material = ids[1];
        }
        return new Plan(List.copyOf(items), orders, new ConcurrentHashMap<>(), categories, category, material,
                new Stats());
    }

    @Override
    public int total(Plan parsed) {
        return parsed.items().size();
    }

    // ------------------------------------------------------------------ write

    @Override
    public UnitOutcome writeUnit(SectionContext context, Plan plan, int index) {
        Item item = plan.items().get(index);
        DeliveryRow row = item.row();
        Long projectId = context.projectId();
        boolean[] requestCreated = {false};
        Long[] requestIdHolder = {null};

        tx.executeWithoutResult(status -> {
            Long requestId = item.orderKey() == null ? null : plan.requestIds().get(item.orderKey());
            if (item.orderKey() != null && requestId == null) {
                requestId = createRequest(projectId, plan.orders().get(item.orderKey()));
                requestCreated[0] = true;
            }
            requestIdHolder[0] = requestId;

            Long materialId = createMaterial(projectId, plan, row);
            Long positionId = createPosition(projectId, plan, item, materialId);
            var request = requestId == null ? null : requestService.getDao().findById(requestId).orElseThrow();
            boolean ordered = item.status().status() == PositionStatus.ORDERED;
            boolean received = item.status().status() == PositionStatus.RECEIVED;
            positionService.applyImportedState(positionId, request, item.status().status(),
                    ordered || received ? item.quantity() : BigDecimal.ZERO,
                    received ? item.quantity() : BigDecimal.ZERO);
        });

        // committed: remember the request of the order and count
        if (requestCreated[0]) {
            plan.requestIds().put(item.orderKey(), requestIdHolder[0]);
            plan.stats().requests.incrementAndGet();
        }
        plan.stats().positions.incrementAndGet();
        return item.status().recognized() && item.quantityParsed() ? UnitOutcome.SUCCEEDED : UnitOutcome.WARNED;
    }

    private Long createRequest(Long projectId, OrderMeta meta) {
        PurchaseRequestServiceExtendedModel model = new PurchaseRequestServiceExtendedModel();
        model.setProjectId(projectId);
        model.setReferenceNumber(cut(meta.reference(), MAX_REFERENCE));
        if (meta.link() != null && meta.link().length() <= MAX_REQUEST_LINK) {
            model.setReferenceLink(meta.link());
        }
        model.setExpectedDeliveryDate(meta.expectedDate());
        model.setDeliveryCategoryId(meta.categoryId());
        return requestService.create(model).getId();
    }

    private Long createMaterial(Long projectId, Plan plan, DeliveryRow row) {
        ProjectMaterialServiceExtendedModel model = new ProjectMaterialServiceExtendedModel();
        model.setProjectId(projectId);
        model.setCategoryId(plan.importCategory());
        model.setMaterialId(plan.importMaterial());
        model.setUnitId(unitId(row.qtyNote()));
        model.setModel(cut(materialName(row), MAX_MODEL));
        if (row.link() != null && row.link().length() <= MAX_LINK) {
            model.setLink(row.link());
        }
        BigDecimal net = purchaseNet(row);
        model.setPurchasePrice(net);
        model.setRetailNet(net);
        model.setRetailGross(positive(row.grossPrice23()));
        model.setCostNet(net == null ? BigDecimal.ZERO : net);
        return materialService.create(model).getId();
    }

    private Long createPosition(Long projectId, Plan plan, Item item, Long materialId) {
        DeliveryRow row = item.row();
        PurchasePositionServiceExtendedModel model = new PurchasePositionServiceExtendedModel();
        model.setProjectId(projectId);
        model.setKind(PositionKind.FINISHING);
        model.setSourcingPath(SourcingPath.AGREED);
        model.setPlannedMaterialId(materialId);
        model.setQuantity(item.quantity());
        model.setUnitId(unitId(row.qtyNote()));
        model.setPlannedPurchasePrice(purchaseNet(row));
        model.setSalePrice(saleNet(row));
        model.setDeliveryCategoryId(categoryOf(plan.categories(), row));
        model.setNotes(notes(row));
        return positionService.create(model).getId();
    }

    // ------------------------------------------------------------------ checkpoints

    @Override
    public List<Checkpoint> checkpoints(SectionContext context, Plan plan) {
        int rows = plan.items().size();
        int created = plan.stats().positions.get();
        int orders = plan.orders().size();
        int requests = plan.stats().requests.get();
        int withStatus = (int) plan.items().stream().filter(i -> !DeliveryStatusMap.isBlank(i.row().status())).count();
        int recognized = (int) plan.items().stream()
                .filter(i -> !DeliveryStatusMap.isBlank(i.row().status()) && i.status().recognized()).count();
        int parsed = (int) plan.items().stream().filter(Item::quantityParsed).count();
        List<Checkpoint> out = new ArrayList<>();
        out.add(checkpoint(CHECKPOINT_POSITIONS, created, rows));
        out.add(checkpoint(CHECKPOINT_REQUESTS, requests, orders));
        out.add(checkpoint(CHECKPOINT_STATUSES, recognized, withStatus));
        out.add(checkpoint(CHECKPOINT_QUANTITIES, parsed, rows));
        return out;
    }

    private static Checkpoint checkpoint(String code, int passed, int total) {
        String result = passed >= total ? "PASSED" : passed * 10 >= total * 9 ? "WARNED" : "FAILED";
        return new Checkpoint(code, result, passed, total, Map.of());
    }

    // ------------------------------------------------------------------ helpers

    /** Gets or creates the placeholder category and base material of the imported project materials. */
    private Long[] importCatalogue() {
        synchronized (DeliveriesSectionWriter.class) {
            Long category = entityManager.createQuery("select c.id from MaterialCategoryEntity c where c.code = :c",
                    Long.class).setParameter("c", IMPORT_CATEGORY_CODE).getResultStream().findFirst()
                    .orElseGet(() -> {
                        MaterialCategoryEntity e = new MaterialCategoryEntity();
                        e.setCode(IMPORT_CATEGORY_CODE);
                        e.setNameRU("Импорт из таблицы");
                        e.setNamePL("Import z arkusza");
                        entityManager.persist(e);
                        entityManager.flush();
                        return e.getId();
                    });
            Long material = entityManager.createQuery("select m.id from MaterialEntity m where m.code = :c",
                    Long.class).setParameter("c", IMPORT_MATERIAL_CODE).getResultStream().findFirst()
                    .orElseGet(() -> {
                        MaterialEntity e = new MaterialEntity();
                        e.setCode(IMPORT_MATERIAL_CODE);
                        e.setNameRU("Позиция из таблицы");
                        e.setNamePL("Pozycja z arkusza");
                        entityManager.persist(e);
                        entityManager.flush();
                        return e.getId();
                    });
            return new Long[] {category, material};
        }
    }

    private Map<String, Long> categoryIndex() {
        Map<String, Long> index = new HashMap<>();
        deliveryCategoryDao.findAll().forEach(c -> {
            if (c.isActive()) {
                for (String name : new String[] {c.getCode(), c.getNamePL(), c.getNameRU()}) {
                    String k = fold(name);
                    if (!k.isEmpty()) {
                        index.putIfAbsent(k, c.getId());
                    }
                }
            }
        });
        return index;
    }

    private static Long categoryOf(Map<String, Long> categories, DeliveryRow row) {
        String k = fold(row.category());
        return k.isEmpty() ? null : categories.get(k);
    }

    private static OrderMeta meta(DeliveryRow row, Map<String, Long> categories) {
        return new OrderMeta(trimToNull(row.orderRef()), trimToNull(row.link()), expectedDate(row),
                categoryOf(categories, row));
    }

    private static OrderMeta mergeMeta(OrderMeta first, OrderMeta next) {
        return new OrderMeta(first.reference(), first.link() != null ? first.link() : next.link(),
                first.expectedDate() != null ? first.expectedDate() : next.expectedDate(),
                first.categoryId() != null ? first.categoryId() : next.categoryId());
    }

    /** The delivery date, else the order date (R13.2). */
    static LocalDate expectedDate(DeliveryRow row) {
        LocalDate d = parseDate(row.deliveryTerm());
        return d != null ? d : parseDate(row.orderDate());
    }

    static LocalDate parseDate(String text) {
        String t = trimToNull(text);
        if (t == null) {
            return null;
        }
        try {
            return LocalDate.parse(t.length() > 10 ? t.substring(0, 10) : t);
        } catch (RuntimeException e) {
            try {
                return LocalDate.parse(t, DOTTED);
            } catch (RuntimeException ignored) {
                return null;
            }
        }
    }

    /** {@code Zamówienie 3} and {@code 3} are one order: the last number of the text, else the folded text. */
    static String orderKey(String orderRef) {
        String t = trimToNull(orderRef);
        if (t == null) {
            return null;
        }
        Matcher m = DIGITS.matcher(t);
        return m.find() ? "n:" + Integer.parseInt(m.group(1)) : "t:" + fold(t);
    }

    /** Net purchase price: the sheet net price, else the 23 % gross price taken back to net. */
    static BigDecimal purchaseNet(DeliveryRow row) {
        BigDecimal net = positive(row.netPrice());
        if (net != null) {
            return net.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal gross = positive(row.grossPrice23());
        return gross == null ? null : gross.divide(VAT_PURCHASE, 2, RoundingMode.HALF_UP);
    }

    /** Net sale price: the 8 % gross price taken back to net. */
    static BigDecimal saleNet(DeliveryRow row) {
        BigDecimal gross = positive(row.grossPrice8());
        return gross == null ? null : gross.divide(VAT_SALE, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal positive(BigDecimal v) {
        return v == null || v.signum() <= 0 ? null : v;
    }

    private static String materialName(DeliveryRow row) {
        String product = trimToNull(row.product());
        String model = trimToNull(row.model());
        if (product == null) {
            return model;
        }
        return model == null || model.equalsIgnoreCase(product) ? product : product + " " + model;
    }

    private static String notes(DeliveryRow row) {
        List<String> parts = new ArrayList<>();
        add(parts, null, row.qtyNote());
        add(parts, "Lokalizacja", row.location());
        add(parts, "Sklep", row.shop());
        add(parts, null, row.comment());
        add(parts, "Proforma", row.proFormaStatus());
        if (row.link() != null && row.link().length() > MAX_LINK) {
            add(parts, "Link", row.link());
        }
        return parts.isEmpty() ? null : cut(String.join("; ", parts), MAX_NOTES);
    }

    private static void add(List<String> parts, String label, String value) {
        String v = trimToNull(value);
        if (v != null) {
            parts.add(label == null ? v : label + ": " + v);
        }
    }

    private Long unitId(String qtyNote) {
        String code = unitCode(qtyNote);
        return unitDao.findByCode(code).or(() -> unitDao.findByCode(DEFAULT_UNIT_CODE))
                .orElseGet(() -> unitDao.findAll().iterator().next()).getId();
    }

    /** The unit named at the start of the quantity note ({@code m2 +zapas}, {@code м2}, {@code m.p}), else piece. */
    static String unitCode(String qtyNote) {
        String t = trimToNull(qtyNote);
        if (t == null) {
            return DEFAULT_UNIT_CODE;
        }
        String token = t.split("[\\s+]", 2)[0].toLowerCase(Locale.ROOT)
                .replace("м", "m").replace("²", "2").replace(".", "");
        return switch (token) {
            case "m2" -> "m2";
            case "m3" -> "m3";
            case "mb", "mp" -> "mb";
            case "kpl" -> "kpl";
            default -> DEFAULT_UNIT_CODE;
        };
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static String fold(String s) {
        if (s == null) {
            return "";
        }
        String f = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .replace('ł', 'l').replace('Ł', 'L');
        return f.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }
}

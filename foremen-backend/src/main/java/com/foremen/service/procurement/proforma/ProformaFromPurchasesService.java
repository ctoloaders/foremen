package com.foremen.service.procurement.proforma;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.foremen.dao.ClientProformaDao;
import com.foremen.dao.ClientProformaLineDao;
import com.foremen.dao.ClientProformaLinePurchaseDao;
import com.foremen.dao.ClientProformaPurchaseDao;
import com.foremen.dao.ClientProformaPurchaseDayDao;
import com.foremen.dao.ConstructionMaterialDao;
import com.foremen.dao.ProcurementLineDao;
import com.foremen.dao.ProjectDao;
import com.foremen.dao.model.ClientProformaEntity;
import com.foremen.dao.model.ClientProformaLineEntity;
import com.foremen.dao.model.ClientProformaLinePurchaseEntity;
import com.foremen.dao.model.ClientProformaPurchaseDayEntity;
import com.foremen.dao.model.ClientProformaPurchaseEntity;
import com.foremen.dao.model.ConstructionMaterialEntity;
import com.foremen.dao.model.ProcurementLineEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.VatRateEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.AdminService;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.audit.AuditLogEntity;
import com.foremen.service.clientpayment.ProjectVatDefaultResolver;
import com.foremen.service.procurement.PurchaseLineSelectability;
import com.foremen.service.procurement.PurchaseRequestOverdue;

import jakarta.persistence.EntityManager;

/**
 * FOR-06-14 (R3.1 - R3.3, R3.8 - R3.10, R4.1 - R4.3): turns purchase lines into a Materials_Draft, either a new
 * {@code CONSTRUCTION_MATERIALS} draft or an addition to an existing one.
 *
 * <p>One transaction: lock the target proforma, then the selected lines (id order), validate the whole request,
 * write the sources and the proforma mark on the lines, rebuild the rows with {@link ProformaPurchaseRowsBuilder}
 * and write the audit entry. Any failure rolls everything back, so a rejected request changes nothing. There is
 * no delivery charge for this type.
 */
@Service
public class ProformaFromPurchasesService {

    static final String ENTITY_NOT_FOUND = "error.entity.not.found";
    static final String EMPTY = "error.proforma.fromPurchases.empty";
    static final String NOT_ACTIVE = "error.proforma.fromPurchases.notActive";
    static final String WRONG_PROJECT = "error.proforma.fromPurchases.wrongProject";
    static final String ALREADY_INVOICED = "error.proforma.fromPurchases.alreadyInvoiced";
    static final String PACKAGE_LINE = "error.proforma.fromPurchases.packageLine";
    static final String NO_PRICE = "error.proforma.fromPurchases.noPrice";
    static final String PRICE_INVALID = "error.proforma.fromPurchases.priceInvalid";
    static final String MODE_REQUIRED = "error.proforma.fromPurchases.modeRequired";
    static final String NO_DELIVERY = "error.proforma.fromPurchases.noDelivery";
    static final String TARGET_NOT_DRAFT = "error.proforma.targetNotDraft";
    static final String TARGET_WRONG_TYPE = "error.proforma.targetWrongType";
    static final String MARKUP_INVALID = "error.proforma.markup.invalid";

    /** {@code markup_percent} is NUMERIC(5,2). */
    private static final BigDecimal MARKUP_MAX = new BigDecimal("999.99");
    private static final String DEFAULT_UNIT = "szt.";
    private static final String DAY_UNIT = "poz.";
    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final int DESCRIPTION_MAX = 500;

    /** Edited Line_Mode price of one source (new draft only). */
    public record LinePrice(Long procurementLineId, BigDecimal clientGross) {
    }

    /** Edited Day_Mode price of one purchase day (new draft only). */
    public record DayPrice(LocalDate day, BigDecimal clientGross) {
    }

    /**
     * The create or add request. {@code targetProformaId == null} creates a new draft; for an existing draft
     * only {@code procurementLineIds} count. {@code deliveryNet} / {@code deliveryVatRateId} exist only to be
     * rejected (D12).
     */
    public record Request(Long targetProformaId, List<Long> procurementLineIds, ProformaPurchaseMode mode,
                          Long vatRateId, BigDecimal markupPercent, List<LinePrice> lines, List<DayPrice> days,
                          BigDecimal deliveryNet, Long deliveryVatRateId) {
    }

    /**
     * @param proformaId the {@code client_proformas} id (the id to pass as {@code targetProformaId})
     * @param paymentId  the unified {@code client_payments} id (the id of the issue endpoint)
     * @param resetDays  Day_Mode days whose row price was reset by the added lines (R3.3)
     */
    public record Result(Long proformaId, Long paymentId, List<LocalDate> resetDays) {
    }

    /** One row of the target picker (R3.1). */
    public record DraftSummary(Long id, Long paymentId, String number, LocalDateTime createdDate,
                               long linesCount, BigDecimal totalGross) {
    }

    private final ClientProformaDao proformaDao;
    private final ClientProformaLineDao lineDao;
    private final ClientProformaPurchaseDao purchaseDao;
    private final ClientProformaPurchaseDayDao dayDao;
    private final ClientProformaLinePurchaseDao linkDao;
    private final ProcurementLineDao procurementLineDao;
    private final ConstructionMaterialDao constructionMaterialDao;
    private final ProjectDao projectDao;
    private final ProjectVatDefaultResolver vatResolver;
    private final ClientProformaService proformaService;
    private final AuditLogDao auditLogDao;
    private final EntityManager entityManager;

    public ProformaFromPurchasesService(ClientProformaDao proformaDao,
                                        ClientProformaLineDao lineDao,
                                        ClientProformaPurchaseDao purchaseDao,
                                        ClientProformaPurchaseDayDao dayDao,
                                        ClientProformaLinePurchaseDao linkDao,
                                        ProcurementLineDao procurementLineDao,
                                        ConstructionMaterialDao constructionMaterialDao,
                                        ProjectDao projectDao,
                                        ProjectVatDefaultResolver vatResolver,
                                        ClientProformaService proformaService,
                                        AuditLogDao auditLogDao,
                                        EntityManager entityManager) {
        this.proformaDao = proformaDao;
        this.lineDao = lineDao;
        this.purchaseDao = purchaseDao;
        this.dayDao = dayDao;
        this.linkDao = linkDao;
        this.procurementLineDao = procurementLineDao;
        this.constructionMaterialDao = constructionMaterialDao;
        this.projectDao = projectDao;
        this.vatResolver = vatResolver;
        this.proformaService = proformaService;
        this.auditLogDao = auditLogDao;
        this.entityManager = entityManager;
    }

    // ------------------------------------------------------------------ list (R3.1)

    /** The project's Materials_Drafts for the target picker; drafts of type {@code POSITIONS} are not returned. */
    @Transactional(readOnly = true)
    public List<DraftSummary> listMaterialsDrafts(Long projectId) {
        proformaService.requireProjectAccess(projectId);
        List<ClientProformaEntity> drafts = proformaDao.findMaterialsDrafts(projectId);
        if (drafts.isEmpty()) {
            return List.of();
        }
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : lineDao.countLinesByProformaIds(
                drafts.stream().map(ClientProformaEntity::getId).toList())) {
            counts.put((Long) row[0], (Long) row[1]);
        }
        List<DraftSummary> result = new ArrayList<>(drafts.size());
        for (ClientProformaEntity d : drafts) {
            result.add(new DraftSummary(d.getId(), d.getPayment().getId(), d.getNumber(), d.getCreatedDate(),
                    counts.getOrDefault(d.getId(), 0L), d.getTotalGross()));
        }
        return result;
    }

    // ------------------------------------------------------------------ create / add (R3.1 - R3.3, R3.8 - R3.10)

    @Transactional
    public Result createOrAdd(Long projectId, Request request) {
        Objects.requireNonNull(request, "request");
        proformaService.requireProjectAccess(projectId);
        if (request.deliveryNet() != null || request.deliveryVatRateId() != null) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, NO_DELIVERY);
        }
        List<Long> lineIds = distinct(request.procurementLineIds());
        if (lineIds.isEmpty()) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, EMPTY);
        }
        ProjectEntity project = projectDao.findById(projectId).orElseThrow(
                () -> new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, "projectId", projectId));
        if (project.getStatus() != ProjectStatus.ACTIVE) {
            throw new ForemenApiException(HttpStatus.CONFLICT, NOT_ACTIVE);
        }

        // 1. lock: the target first, then the lines in id order
        ClientProformaEntity target = null;
        if (request.targetProformaId() != null) {
            target = proformaDao.findByIdForUpdate(request.targetProformaId()).orElseThrow(
                    () -> new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, request.targetProformaId()));
            checkTarget(target, projectId);
        }
        List<ProcurementLineEntity> lines = procurementLineDao.findAllByIdInForUpdate(lineIds);
        checkLines(lines, lineIds, projectId);

        // 2. markup / prices (new draft only)
        boolean isNew = target == null;
        if (isNew) {
            validateMarkup(request.markupPercent());
            validatePrices(request, lines);
        }

        ClientProformaEntity proforma;
        String before = null;
        List<LocalDate> resetDays = List.of();
        List<ClientProformaPurchaseEntity> existing = List.of();
        if (isNew) {
            proforma = createDraft(project, request);
        } else {
            proforma = target;
            existing = purchaseDao.findByProformaIdWithLines(proforma.getId());
            before = snapshot(proforma, existing);
        }

        // 3. sources and the proforma mark (same transaction, R3.8)
        List<ClientProformaPurchaseEntity> added = new ArrayList<>(lines.size());
        Map<Long, BigDecimal> linePrices = new HashMap<>();
        if (isNew && request.lines() != null) {
            request.lines().forEach(l -> linePrices.put(l.procurementLineId(), l.clientGross()));
        }
        for (ProcurementLineEntity line : lines) {
            ClientProformaPurchaseEntity source = new ClientProformaPurchaseEntity();
            source.setProforma(proforma);
            source.setProcurementLine(line);
            source.setClientGrossOverride(linePrices.get(line.getId()));
            added.add(source);
            line.setClientProformaId(proforma.getId());
        }
        purchaseDao.saveAll(added);

        // 4. day overrides: stored for a new draft, reset for the days that receive a line (R3.3)
        if (isNew) {
            if (proforma.getPurchaseMode() == ProformaPurchaseMode.DAY && request.days() != null) {
                for (DayPrice d : request.days()) {
                    dayDao.save(new ClientProformaPurchaseDayEntity(proforma, d.day(), d.clientGross()));
                }
            }
        } else if (proforma.getPurchaseMode() == ProformaPurchaseMode.DAY) {
            resetDays = resetDays(proforma, existing, added);
        }
        entityManager.flush();

        // 5. rebuild rows and totals, audit
        List<ClientProformaPurchaseEntity> all = new ArrayList<>(existing);
        all.addAll(added);
        rebuild(proforma, all);
        saveAudit(before, snapshot(proforma, all), proforma, isNew ? "CREATE" : "UPDATE");
        return new Result(proforma.getId(), proforma.getPayment().getId(), resetDays);
    }

    // ------------------------------------------------------------------ draft editor (R2.10, R3.5, R4.3)

    /**
     * The editor state of a Materials_Draft. {@code lines} lists the sources that stay (an omitted source is
     * removed) with their edited Line_Mode price or {@code null}; {@code days} are the edited Day_Mode prices.
     */
    public record DraftRequest(ProformaPurchaseMode mode, Long vatRateId, BigDecimal markupPercent,
                               List<LinePrice> lines, List<DayPrice> days) {
    }

    /**
     * Saves the full editor state: mode, VAT, Markup, price overrides and the set of source lines. Removed
     * lines lose the proforma mark. A Markup change does not touch the overrides, so edited rows keep their price.
     * Rows and totals are rebuilt; one audit entry is written.
     */
    @Transactional
    public Result updateDraft(Long projectId, Long proformaId, DraftRequest request) {
        Objects.requireNonNull(request, "request");
        proformaService.requireProjectAccess(projectId);
        if (request.mode() == null) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, MODE_REQUIRED);
        }
        validateMarkup(request.markupPercent());
        ProjectEntity project = projectDao.findById(projectId).orElseThrow(
                () -> new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, "projectId", projectId));
        if (project.getStatus() != ProjectStatus.ACTIVE) {
            throw new ForemenApiException(HttpStatus.CONFLICT, NOT_ACTIVE);
        }
        ClientProformaEntity proforma = proformaDao.findByIdForUpdate(proformaId).orElseThrow(
                () -> new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, proformaId));
        checkTarget(proforma, projectId);

        List<ClientProformaPurchaseEntity> existing = purchaseDao.findByProformaIdWithLines(proformaId);
        Map<Long, ClientProformaPurchaseEntity> byLineId = new LinkedHashMap<>();
        existing.forEach(s -> byLineId.put(s.getProcurementLine().getId(), s));

        // kept sources and their prices; every id must be a source of this draft
        Map<Long, BigDecimal> keptPrices = new LinkedHashMap<>();
        if (request.lines() != null) {
            for (LinePrice p : request.lines()) {
                if (p == null || p.procurementLineId() == null || !byLineId.containsKey(p.procurementLineId())
                        || keptPrices.containsKey(p.procurementLineId())
                        || (p.clientGross() != null && p.clientGross().signum() < 0)) {
                    throw new ForemenApiException(HttpStatus.BAD_REQUEST, PRICE_INVALID);
                }
                keptPrices.put(p.procurementLineId(), p.clientGross());
            }
        }
        if (keptPrices.isEmpty()) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, EMPTY);
        }
        Set<LocalDate> keptDays = new HashSet<>();
        keptPrices.keySet().forEach(id -> keptDays.add(purchaseDay(byLineId.get(id).getProcurementLine())));
        Map<LocalDate, BigDecimal> dayPrices = new LinkedHashMap<>();
        if (request.days() != null) {
            for (DayPrice p : request.days()) {
                if (p == null || p.day() == null || !keptDays.contains(p.day()) || dayPrices.containsKey(p.day())
                        || p.clientGross() == null || p.clientGross().signum() < 0) {
                    throw new ForemenApiException(HttpStatus.BAD_REQUEST, PRICE_INVALID);
                }
                dayPrices.put(p.day(), p.clientGross());
            }
        }
        VatRateEntity vat = request.vatRateId() == null
                ? proforma.getVatRate() : entityManager.find(VatRateEntity.class, request.vatRateId());
        if (vat == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, "vatRateId", request.vatRateId());
        }

        String before = snapshot(proforma, existing);
        procurementLineDao.findAllByIdInForUpdate(new ArrayList<>(byLineId.keySet()));

        // removed sources: links first (FK), then the sources, then the proforma mark
        List<ClientProformaPurchaseEntity> removed = new ArrayList<>();
        List<ClientProformaPurchaseEntity> kept = new ArrayList<>();
        for (ClientProformaPurchaseEntity s : existing) {
            (keptPrices.containsKey(s.getProcurementLine().getId()) ? kept : removed).add(s);
        }
        if (!removed.isEmpty()) {
            linkDao.deleteByProformaId(proformaId);
            for (ClientProformaPurchaseEntity s : removed) {
                s.getProcurementLine().setClientProformaId(null);
            }
            purchaseDao.deleteAll(removed);
            entityManager.flush();
        }
        for (ClientProformaPurchaseEntity s : kept) {
            s.setClientGrossOverride(keptPrices.get(s.getProcurementLine().getId()));
        }
        purchaseDao.saveAll(kept);

        // Day_Mode overrides are replaced as sent
        dayDao.deleteAll(dayDao.findByProformaId(proformaId));
        entityManager.flush();
        for (Map.Entry<LocalDate, BigDecimal> d : dayPrices.entrySet()) {
            dayDao.save(new ClientProformaPurchaseDayEntity(proforma, d.getKey(), d.getValue()));
        }

        proforma.setPurchaseMode(request.mode());
        proforma.setVatRate(vat);
        proforma.setMarkupPercent(request.markupPercent() == null
                ? BigDecimal.ZERO.setScale(2) : request.markupPercent().setScale(2));
        proformaDao.save(proforma);
        entityManager.flush();

        rebuild(proforma, kept);
        saveAudit(before, snapshot(proforma, kept), proforma, "UPDATE");
        return new Result(proforma.getId(), proforma.getPayment().getId(), List.of());
    }

    // ------------------------------------------------------------------ rebuild (shared with the editor, 2.5)

    /**
     * Rebuilds the rows, their source links and the totals of a Materials_Draft from its state: sources,
     * mode, VAT, Markup and overrides. Existing rows and links are replaced.
     */
    @Transactional
    public void rebuild(ClientProformaEntity proforma, List<ClientProformaPurchaseEntity> sources) {
        VatRateEntity vat = proforma.getVatRate();
        if (vat == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, "vatRateId", null);
        }
        Map<LocalDate, BigDecimal> dayOverrides = new HashMap<>();
        for (ClientProformaPurchaseDayEntity d : dayDao.findByProformaId(proforma.getId())) {
            dayOverrides.put(d.getPurchaseDay(), d.getClientGrossOverride());
        }
        List<ProformaPurchaseRowsBuilder.Source> builderSources = new ArrayList<>(sources.size());
        Map<Long, ClientProformaPurchaseEntity> byLineId = new LinkedHashMap<>();
        for (ClientProformaPurchaseEntity s : sources) {
            ProcurementLineEntity l = s.getProcurementLine();
            byLineId.put(l.getId(), s);
            builderSources.add(new ProformaPurchaseRowsBuilder.Source(l.getId(), purchaseDay(l), description(l),
                    quantity(l), unitName(l), purchaseGross(l), s.getClientGrossOverride()));
        }
        ProformaPurchaseRowsBuilder.Result built = ProformaPurchaseRowsBuilder.build(
                new ProformaPurchaseRowsBuilder.Input(proforma.getPurchaseMode(), proforma.getMarkupPercent(),
                        vat.getRate(), builderSources, dayOverrides));

        linkDao.deleteByProformaId(proforma.getId());
        lineDao.deleteAllByProformaId(proforma.getId());
        entityManager.flush();

        List<ClientProformaLineEntity> rows = new ArrayList<>(built.rows().size());
        int lineNo = 1;
        for (ProformaPurchaseRowsBuilder.Row r : built.rows()) {
            ClientProformaLineEntity line = new ClientProformaLineEntity();
            line.setProforma(proforma);
            line.setKind(r.kind());
            line.setLineNo(lineNo++);
            line.setDescription(r.kind() == ProformaLineKind.PURCHASE_DAY
                    ? "Zakup z dnia " + DAY_FORMAT.format(r.purchaseDay()) : r.description());
            line.setQuantity(r.quantity());
            line.setUnitName(r.kind() == ProformaLineKind.PURCHASE_DAY ? DAY_UNIT : r.unitName());
            line.setUnitSaleNet(r.unitSaleNet());
            line.setVatRate(vat);
            line.setVatRatePercent(vat.getRate());
            line.setNet(r.net());
            line.setVat(r.vat());
            line.setGross(r.gross());
            line.setActive(true);
            rows.add(line);
        }
        lineDao.saveAll(rows);
        entityManager.flush();

        List<ClientProformaLinePurchaseEntity> links = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            for (Long lineId : built.rows().get(i).sourceLineIds()) {
                links.add(new ClientProformaLinePurchaseEntity(rows.get(i), byLineId.get(lineId)));
            }
        }
        linkDao.saveAll(links);

        proforma.setTotalNet(built.totals().net());
        proforma.setTotalVat(built.totals().vat());
        proforma.setTotalGross(built.totals().gross());
        proformaDao.save(proforma);
        entityManager.flush();
    }

    // ------------------------------------------------------------------ helpers

    private ClientProformaEntity createDraft(ProjectEntity project, Request request) {
        VatRateEntity vat = request.vatRateId() != null
                ? entityManager.find(VatRateEntity.class, request.vatRateId())
                : vatResolver.resolve(project);
        if (vat == null) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, "vatRateId", request.vatRateId());
        }
        ClientProformaEntity e = new ClientProformaEntity();
        e.setProject(project);
        e.setStatus(ProformaStatus.DRAFT);
        e.setType(ProformaType.CONSTRUCTION_MATERIALS);
        e.setPurchaseMode(request.mode() == null ? ProformaPurchaseMode.LINE : request.mode());
        e.setMarkupPercent(request.markupPercent() == null
                ? BigDecimal.ZERO.setScale(2) : request.markupPercent().setScale(2));
        e.setVatRate(vat);
        proformaDao.save(e);
        entityManager.flush();
        return e;
    }

    private static void checkTarget(ClientProformaEntity target, Long projectId) {
        if (!Objects.equals(target.getProject().getId(), projectId)) {
            throw new ForemenApiException(HttpStatus.NOT_FOUND, ENTITY_NOT_FOUND, target.getId());
        }
        if (target.getType() != ProformaType.CONSTRUCTION_MATERIALS) {
            throw new ForemenApiException(HttpStatus.CONFLICT, TARGET_WRONG_TYPE);
        }
        if (target.getStatus() != ProformaStatus.DRAFT) {
            throw new ForemenApiException(HttpStatus.CONFLICT, TARGET_NOT_DRAFT);
        }
    }

    /** R3.9: project, package mark, existing proforma and price are checked for every line before anything is written. */
    private void checkLines(List<ProcurementLineEntity> lines, List<Long> requested, Long projectId) {
        Set<Long> found = new HashSet<>();
        lines.forEach(l -> found.add(l.getId()));
        for (Long id : requested) {
            if (!found.contains(id)) {
                throw new ForemenApiException(HttpStatus.BAD_REQUEST, WRONG_PROJECT, id)
                        .withParams(Map.of("procurementLineId", id));
            }
        }
        Long packageMaterialId = constructionMaterialDao.findFirstByPackageConsumptionTrue()
                .map(ConstructionMaterialEntity::getId).orElse(null);
        for (ProcurementLineEntity l : lines) {
            ProjectEntity p = l.getDocument() == null ? null : l.getDocument().getProject();
            if (p == null || !Objects.equals(p.getId(), projectId)) {
                throw new ForemenApiException(HttpStatus.BAD_REQUEST, WRONG_PROJECT, l.getId())
                        .withParams(Map.of("procurementLineId", l.getId()));
            }
            PurchaseLineSelectability s = PurchaseLineSelectability.evaluate(l.getClientProformaId(),
                    l.getMatchedMaterialId(), packageMaterialId, l.getUnitPrice(), l.getLineTotal());
            String key = switch (s) {
                case SELECTABLE -> null;
                case INVOICED -> ALREADY_INVOICED;
                case PACKAGE -> PACKAGE_LINE;
                case NO_PRICE -> NO_PRICE;
            };
            if (key != null) {
                throw new ForemenApiException(HttpStatus.CONFLICT, key, l.getId())
                        .withParams(Map.of("procurementLineId", l.getId()));
            }
        }
    }

    /** R3.10: {@code >= 0}, at most 2 decimals, fits NUMERIC(5,2). */
    static void validateMarkup(BigDecimal markup) {
        if (markup == null) {
            return;
        }
        if (markup.signum() < 0 || markup.stripTrailingZeros().scale() > 2 || markup.compareTo(MARKUP_MAX) > 0) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, MARKUP_INVALID)
                    .withParams(Map.of("field", "markupPercent"));
        }
    }

    private static void validatePrices(Request request, List<ProcurementLineEntity> lines) {
        Set<Long> ids = new HashSet<>();
        Set<LocalDate> days = new HashSet<>();
        for (ProcurementLineEntity l : lines) {
            ids.add(l.getId());
            days.add(purchaseDay(l));
        }
        if (request.lines() != null) {
            for (LinePrice p : request.lines()) {
                if (p == null || p.procurementLineId() == null || !ids.contains(p.procurementLineId())
                        || p.clientGross() == null || p.clientGross().signum() < 0) {
                    throw new ForemenApiException(HttpStatus.BAD_REQUEST, PRICE_INVALID);
                }
            }
        }
        if (request.days() != null) {
            for (DayPrice p : request.days()) {
                if (p == null || p.day() == null || !days.contains(p.day())
                        || p.clientGross() == null || p.clientGross().signum() < 0) {
                    throw new ForemenApiException(HttpStatus.BAD_REQUEST, PRICE_INVALID);
                }
            }
        }
    }

    /** R3.3: a day that already had a row and receives a new line loses its edited price. */
    private List<LocalDate> resetDays(ClientProformaEntity proforma, List<ClientProformaPurchaseEntity> existing,
                                      List<ClientProformaPurchaseEntity> added) {
        Set<LocalDate> existingDays = new HashSet<>();
        existing.forEach(s -> existingDays.add(purchaseDay(s.getProcurementLine())));
        Set<LocalDate> reset = new TreeSet<>();
        for (ClientProformaPurchaseEntity s : added) {
            LocalDate day = purchaseDay(s.getProcurementLine());
            if (existingDays.contains(day)) {
                reset.add(day);
            }
        }
        for (ClientProformaPurchaseDayEntity d : dayDao.findByProformaId(proforma.getId())) {
            if (reset.contains(d.getPurchaseDay())) {
                dayDao.delete(d);
            }
        }
        return List.copyOf(reset);
    }

    private static List<Long> distinct(List<Long> ids) {
        if (ids == null) {
            return List.of();
        }
        Set<Long> set = new LinkedHashSet<>();
        for (Long id : ids) {
            if (id == null) {
                throw new ForemenApiException(HttpStatus.BAD_REQUEST, EMPTY);
            }
            set.add(id);
        }
        return new ArrayList<>(set);
    }

    // ------------------------------------------------------------------ line to row values

    static LocalDate purchaseDay(ProcurementLineEntity l) {
        return l.getDocument().getUploadedAt().atZoneSameInstant(PurchaseRequestOverdue.ZONE).toLocalDate();
    }

    static BigDecimal quantity(ProcurementLineEntity l) {
        return l.getQuantity() == null || l.getQuantity().signum() <= 0 ? BigDecimal.ONE : l.getQuantity();
    }

    /** Line total when known, else unit price × quantity. */
    static BigDecimal purchaseGross(ProcurementLineEntity l) {
        if (l.getLineTotal() != null) {
            return l.getLineTotal();
        }
        return l.getUnitPrice().multiply(quantity(l));
    }

    private static String description(ProcurementLineEntity l) {
        String name = l.getRawName() == null ? "" : l.getRawName().trim();
        if (name.isEmpty()) {
            name = "#" + l.getId();
        }
        return name.length() > DESCRIPTION_MAX ? name.substring(0, DESCRIPTION_MAX) : name;
    }

    private static String unitName(ProcurementLineEntity l) {
        String unit = l.getUnitHint() == null ? "" : l.getUnitHint().trim();
        if (unit.isEmpty()) {
            return DEFAULT_UNIT;
        }
        return unit.length() > 50 ? unit.substring(0, 50) : unit;
    }

    // ------------------------------------------------------------------ audit (R4.3)

    private void saveAudit(String before, String after, ClientProformaEntity proforma, String operation) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        AuditLogEntity log = new AuditLogEntity();
        log.setEntityClass(ClientProformaEntity.class.getSimpleName());
        log.setEntityId(proforma.getId());
        log.setOperation(operation);
        log.setPerformedBy(auth != null && auth.isAuthenticated() ? auth.getName() : "SYSTEM");
        log.setPerformedAt(LocalDateTime.now());
        log.setSnapshotBefore(before);
        log.setSnapshotAfter(after);
        auditLogDao.save(log);
    }

    /** Flat, cycle-free snapshot of the draft state. */
    static String snapshot(ClientProformaEntity e, List<ClientProformaPurchaseEntity> sources) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("id", e.getId());
        snap.put("projectId", e.getProject() == null ? null : e.getProject().getId());
        snap.put("type", e.getType());
        snap.put("status", e.getStatus());
        snap.put("purchaseMode", e.getPurchaseMode());
        snap.put("markupPercent", e.getMarkupPercent());
        snap.put("vatRateId", e.getVatRate() == null ? null : e.getVatRate().getId());
        snap.put("totalNet", e.getTotalNet());
        snap.put("totalVat", e.getTotalVat());
        snap.put("totalGross", e.getTotalGross());
        snap.put("procurementLineIds", sources.stream().map(s -> s.getProcurementLine().getId()).sorted().toList());
        try {
            return AdminService.AUDIT_OBJECT_MAPPER.writeValueAsString(snap);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize proforma audit snapshot", ex);
        }
    }
}

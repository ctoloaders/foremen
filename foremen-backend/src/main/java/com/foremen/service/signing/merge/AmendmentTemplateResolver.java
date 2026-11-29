package com.foremen.service.signing.merge;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.stereotype.Component;

import com.foremen.dao.EstimateAmendmentDao;
import com.foremen.dao.model.AmendmentLineEntity;
import com.foremen.dao.model.ChangeType;
import com.foremen.dao.model.EstimateAmendmentEntity;
import com.foremen.dao.model.SignableDocumentEntity;
import com.foremen.dao.model.WorkItemEntity;
import com.foremen.service.execution.amendment.ScheduleDeltaCalculator;

/**
 * Amendment (aneks) fields for the AMENDMENT document template (FOR-06-09 bug-report Round 1 #1).
 * The amendment is found through the document's {@code sourceRef} (the amendment id, set when the
 * amendment is sent for signing).
 *
 * <ul>
 *   <li>{@code {amendment.number}} — the amendment's sequence number;</li>
 *   <li>{@code {amendment.previousEndDate}} / {@code {amendment.newEndDate}} — the project end date
 *       before / after the amendment's net schedule change;</li>
 *   <li>{@code {amendment.linesRows}} — one HTML table row per cost line (no., work and room,
 *       quantity, unit, unit net price, net value), values HTML-escaped;</li>
 *   <li>{@code {amendment.totalNet}} — the sum of the line values.</li>
 * </ul>
 */
@Component
public class AmendmentTemplateResolver implements MergeFieldResolver {

    static final String NUMBER = "amendment.number";
    static final String PREVIOUS_END_DATE = "amendment.previousEndDate";
    static final String NEW_END_DATE = "amendment.newEndDate";
    static final String LINES_ROWS = "amendment.linesRows";
    static final String TOTAL_NET = "amendment.totalNet";
    private static final String AMENDMENT_TYPE_CODE = "AMENDMENT";
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final EstimateAmendmentDao amendmentDao;
    private final ScheduleDeltaCalculator scheduleDeltaCalculator;

    public AmendmentTemplateResolver(EstimateAmendmentDao amendmentDao, ScheduleDeltaCalculator scheduleDeltaCalculator) {
        this.amendmentDao = amendmentDao;
        this.scheduleDeltaCalculator = scheduleDeltaCalculator;
    }

    @Override
    public boolean supports(String token) {
        return NUMBER.equals(token) || PREVIOUS_END_DATE.equals(token) || NEW_END_DATE.equals(token)
                || LINES_ROWS.equals(token) || TOTAL_NET.equals(token);
    }

    @Override
    public String resolve(String token, MergeContext ctx) {
        EstimateAmendmentEntity amendment = amendmentOf(ctx.document()).orElse(null);
        if (amendment == null) {
            return null;
        }
        return switch (token) {
            case NUMBER -> amendment.getSeqNo() == null ? null : String.valueOf(amendment.getSeqNo());
            case PREVIOUS_END_DATE -> format(endDate(amendment));
            case NEW_END_DATE -> format(newEndDate(amendment));
            case LINES_ROWS -> rows(costLines(amendment), ctx.document().getTemplateLocale());
            case TOTAL_NET -> money(total(costLines(amendment)));
            default -> null;
        };
    }

    private Optional<EstimateAmendmentEntity> amendmentOf(SignableDocumentEntity doc) {
        if (doc == null || doc.getDocumentType() == null
                || !AMENDMENT_TYPE_CODE.equals(doc.getDocumentType().getCode())
                || doc.getSourceRef() == null || doc.getSourceRef().isBlank()) {
            return Optional.empty();
        }
        try {
            return amendmentDao.findById(Long.valueOf(doc.getSourceRef().trim()));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private static LocalDate endDate(EstimateAmendmentEntity amendment) {
        return amendment.getProject() == null ? null : amendment.getProject().getEndDate();
    }

    private LocalDate newEndDate(EstimateAmendmentEntity amendment) {
        LocalDate end = endDate(amendment);
        if (end == null) {
            return null;
        }
        int net = scheduleDeltaCalculator.netHalfDays(amendment.getLines());
        return net == 0 ? end : scheduleDeltaCalculator.shift(end, net);
    }

    /** The cost lines (additional works and volume changes), ordered by work code, then room. */
    static List<AmendmentLineEntity> costLines(EstimateAmendmentEntity amendment) {
        List<AmendmentLineEntity> lines = new ArrayList<>();
        for (AmendmentLineEntity line : amendment.getLines()) {
            if (line != null && line.getChangeType() != ChangeType.SCHEDULE_CHANGE && line.getWorkItem() != null) {
                lines.add(line);
            }
        }
        lines.sort(Comparator
                .comparing((AmendmentLineEntity l) -> l.getWorkItem().getCode(),
                        Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                .thenComparing(l -> l.getRoom() == null ? null : l.getRoom().getId(),
                        Comparator.nullsLast(Comparator.naturalOrder())));
        return lines;
    }

    static BigDecimal value(AmendmentLineEntity line) {
        BigDecimal qty = line.getDeltaQuantity() == null ? BigDecimal.ZERO : line.getDeltaQuantity();
        BigDecimal price = line.getExtraUnitPrice() == null ? BigDecimal.ZERO : line.getExtraUnitPrice();
        return qty.multiply(price).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal total(List<AmendmentLineEntity> lines) {
        BigDecimal sum = BigDecimal.ZERO;
        for (AmendmentLineEntity line : lines) {
            sum = sum.add(value(line));
        }
        return sum;
    }

    static String rows(List<AmendmentLineEntity> lines) {
        return rows(lines, null);
    }

    /**
     * One HTML row per cost line. A work item and a room type expose a single {@code name}: a
     * {@code RU} document uses {@code nameRU}, every other locale (including {@code PL} and
     * {@code BILINGUAL}) uses {@code namePL}, then the other language, then the code.
     */
    static String rows(List<AmendmentLineEntity> lines, String locale) {
        StringBuilder html = new StringBuilder();
        int no = 1;
        for (AmendmentLineEntity line : lines) {
            WorkItemEntity work = line.getWorkItem();
            String name = localizedName(locale, work.getNamePL(), work.getNameRU(), work.getCode());
            String room = line.getRoom() == null ? null : roomName(line, locale);
            String scope = room == null ? name : name + " — " + room;
            String unit = work.getUnit() == null ? "" : firstNonBlank(work.getUnit().getCode(), "", "");
            html.append("<tr>")
                    .append(td(String.valueOf(no++)))
                    .append(td(scope))
                    .append(td(quantity(line.getDeltaQuantity())))
                    .append(td(unit))
                    .append(td(money(line.getExtraUnitPrice())))
                    .append(td(money(value(line))))
                    .append("</tr>");
        }
        return html.toString();
    }

    private static String roomName(AmendmentLineEntity line, String locale) {
        var room = line.getRoom();
        String label = room.getLabel();
        if (label != null && !label.isBlank()) {
            return label;
        }
        if (room.getRoomType() != null) {
            return localizedName(locale, room.getRoomType().getNamePL(), room.getRoomType().getNameRU(),
                    room.getRoomType().getCode());
        }
        return null;
    }

    /** {@code RU} prefers {@code nameRU}; every other document language prefers {@code namePL}. */
    static String localizedName(String locale, String namePl, String nameRu, String code) {
        boolean russian = locale != null && locale.equalsIgnoreCase("RU");
        return russian ? firstNonBlank(nameRu, namePl, code) : firstNonBlank(namePl, nameRu, code);
    }

    private static String td(String text) {
        return "<td>" + escape(text) + "</td>";
    }

    static String money(BigDecimal value) {
        if (value == null) {
            return null;
        }
        DecimalFormat format = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(new Locale("pl", "PL")));
        return format.format(value.setScale(2, RoundingMode.HALF_UP));
    }

    private static String quantity(BigDecimal value) {
        if (value == null) {
            return "";
        }
        DecimalFormat format = new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(new Locale("pl", "PL")));
        return format.format(value);
    }

    private static String format(LocalDate date) {
        return date == null ? null : date.format(DATE_FORMAT);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return "";
    }

    static String escape(String text) {
        if (text == null) {
            return "";
        }
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}

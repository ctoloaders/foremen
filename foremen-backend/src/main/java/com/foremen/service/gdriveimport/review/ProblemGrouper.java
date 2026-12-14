package com.foremen.service.gdriveimport.review;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.foremen.service.gdriveimport.GdriveImportSectionCode;

/**
 * FOR-05-04b (Requirement 22.5; design B13) - merges raw problems with the same code, section and
 * discriminator into one problem with the list of rows and the summed impact, orders them by severity
 * ({@code ERROR} first), section order and impact (amount, then items; larger first), caps the list at
 * {@link #MAX_PROBLEMS} (the last entry is then a {@code moreProblems} problem with the hidden count) and
 * numbers the result {@code 1..n}.
 */
public final class ProblemGrouper {

    public static final int MAX_PROBLEMS = 50;
    /** Rows kept per problem; the real count goes to the {@code rowsTotal} param. */
    public static final int MAX_ROWS = 200;

    private ProblemGrouper() {
    }

    public static List<Problem> group(List<RawProblem> raws) {
        Map<String, Acc> groups = new LinkedHashMap<>();
        for (RawProblem r : raws) {
            String key = r.code() + '|' + r.section().name() + '|' + Objects.toString(r.discriminator(), "");
            groups.computeIfAbsent(key, k -> new Acc(r)).add(r);
        }
        List<Acc> sorted = new ArrayList<>(groups.values());
        sorted.sort(ORDER);

        List<Problem> out = new ArrayList<>();
        int keep = sorted.size() > MAX_PROBLEMS ? MAX_PROBLEMS - 1 : sorted.size();
        for (int i = 0; i < keep; i++) {
            out.add(sorted.get(i).toProblem(i + 1));
        }
        if (sorted.size() > keep) {
            int hidden = sorted.size() - keep;
            out.add(new Problem(out.size() + 1, Problem.Severity.WARNING, GdriveImportSectionCode.PROJECT,
                    ProblemCatalog.MORE_PROBLEMS, Map.of("count", hidden), null, hidden, List.of(),
                    ProblemCatalog.action(ProblemCatalog.MORE_PROBLEMS, GdriveImportSectionCode.PROJECT)));
        }
        return List.copyOf(out);
    }

    private static final Comparator<Acc> ORDER = Comparator
            .<Acc, Integer>comparing(a -> a.severity.ordinal())
            .thenComparingInt(a -> a.section.ordinal())
            .thenComparing((Acc a) -> a.amount == null ? BigDecimal.ZERO : a.amount, Comparator.reverseOrder())
            .thenComparing((Acc a) -> a.items == null ? 0 : a.items, Comparator.reverseOrder())
            .thenComparing(a -> a.code)
            .thenComparing(a -> Objects.toString(a.discriminator, ""));

    private static final class Acc {
        final String code;
        final GdriveImportSectionCode section;
        final String discriminator;
        final Map<String, Object> params;
        Problem.Severity severity;
        BigDecimal amount;
        Integer items;
        final List<Problem.RowRef> rows = new ArrayList<>();
        int rowsTotal;

        Acc(RawProblem first) {
            this.code = first.code();
            this.section = first.section();
            this.discriminator = first.discriminator();
            this.params = new LinkedHashMap<>(first.params());
            this.severity = first.severity();
        }

        void add(RawProblem r) {
            if (r.severity().ordinal() < severity.ordinal()) {
                severity = r.severity();
            }
            if (r.amount() != null) {
                amount = amount == null ? r.amount() : amount.add(r.amount());
            }
            if (r.items() != null) {
                items = items == null ? r.items() : items + r.items();
            }
            rowsTotal += r.rows().size();
            for (Problem.RowRef ref : r.rows()) {
                if (rows.size() < MAX_ROWS) {
                    rows.add(ref);
                }
            }
        }

        Problem toProblem(int no) {
            Map<String, Object> p = new LinkedHashMap<>(params);
            if (rowsTotal > rows.size()) {
                p.put("rowsTotal", rowsTotal);
            }
            return new Problem(no, severity, section, code, p, amount, items, List.copyOf(rows),
                    ProblemCatalog.action(code, section));
        }
    }
}

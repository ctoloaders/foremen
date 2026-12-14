package com.foremen.service.gdriveimport.review;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import com.foremen.service.gdriveimport.GdriveImportSectionCode;

/**
 * FOR-05-04b (design B13) - a problem before grouping: one list entry set, one checkpoint or one failed
 * section. {@code ProblemGrouper} merges raw problems with the same code, section and discriminator.
 *
 * @param discriminator tells apart problems that share a code and a section, for example the checkpoint
 *                      code of a {@code checkpointFailed} problem; {@code null} for none
 * @param amount        impact in the project currency, or {@code null}
 * @param items         impact as an item count, or {@code null}
 */
public record RawProblem(String code, GdriveImportSectionCode section, Problem.Severity severity,
                         String discriminator, Map<String, Object> params, List<Problem.RowRef> rows,
                         BigDecimal amount, Integer items) {

    public RawProblem {
        params = params == null ? Map.of() : params;
        rows = rows == null ? List.of() : rows;
    }
}

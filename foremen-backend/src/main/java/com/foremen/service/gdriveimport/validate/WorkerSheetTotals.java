package com.foremen.service.gdriveimport.validate;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.Worker;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkerLine;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkersData;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Per worker sheet: the sum of the lines against the sheet total. A line without a sum counts as
 * price times quantity. Catches a line that the sheet total leaves out (a fuel line, for instance).
 * Requirement 10.6.
 */
@Component
public class WorkerSheetTotals implements Validator {

    public static final String CODE = "workerSheetTotals";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public ParseGroup ownerGroup() {
        return ParseGroup.WORKERS;
    }

    @Override
    public ParseGroup reparseGroup() {
        return ParseGroup.WORKERS;
    }

    @Override
    public ValidationResult validate(ValidationContext ctx) {
        Optional<WorkersData> data = ctx.data(ParseGroup.WORKERS, WorkersData.class);
        if (data.isEmpty()) {
            return ValidationResult.inputMissing(CODE, "WORKERS");
        }
        List<ValidationResult.Mismatch> mismatches = new ArrayList<>();
        for (Worker w : data.get().workers()) {
            if (w.total() == null) {
                continue;
            }
            BigDecimal lines = Figures.sum(w.lines(), WorkerSheetTotals::lineSum);
            if (!ctx.tolerances().moneyEqual(w.total(), lines)) {
                mismatches.add(new ValidationResult.Mismatch("worker:" + w.name(), w.total(), lines, null));
            }
        }
        return ValidationResult.banded(CODE, mismatches, ctx.tolerances(), Tolerances.Unit.MONEY);
    }

    static BigDecimal lineSum(WorkerLine l) {
        if (l.sum() != null) {
            return l.sum();
        }
        return l.price() != null && l.qty() != null ? l.price().multiply(l.qty()) : null;
    }
}

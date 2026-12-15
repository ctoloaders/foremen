package com.foremen.service.gdriveimport.validate;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.Payment;
import com.foremen.service.gdriveimport.parse.ParseModel.RozliczenieData;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/** Sum of the payment rows' totals against the summary total. Requirement 12.5. */
@Component
public class RozliczenieTotals implements Validator {

    public static final String CODE = "rozliczenieTotals";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public ParseGroup ownerGroup() {
        return ParseGroup.ROZLICZENIE;
    }

    @Override
    public ParseGroup reparseGroup() {
        return ParseGroup.ROZLICZENIE;
    }

    @Override
    public ValidationResult validate(ValidationContext ctx) {
        Optional<RozliczenieData> data = ctx.data(ParseGroup.ROZLICZENIE, RozliczenieData.class);
        if (data.isEmpty()) {
            return ValidationResult.inputMissing(CODE, "ROZLICZENIE");
        }
        BigDecimal declared = data.get().summary() == null ? null : data.get().summary().total();
        if (declared == null) {
            return ValidationResult.inputMissing(CODE, "summary.total");
        }
        BigDecimal actual = Figures.sum(data.get().payments(),
                (Payment p) -> p.amounts() == null ? null : p.amounts().total());
        if (ctx.tolerances().moneyEqual(declared, actual)) {
            return ValidationResult.pass(CODE);
        }
        return ValidationResult.banded(CODE,
                List.of(new ValidationResult.Mismatch("total", declared, actual, null)),
                ctx.tolerances(), Tolerances.Unit.MONEY);
    }
}

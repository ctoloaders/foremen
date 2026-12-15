package com.foremen.service.gdriveimport.validate;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.WymiaryData;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

/** Sum of the room floor areas against the totals column. Requirement 5.7. */
@Component
public class WymiaryFloorSum implements Validator {

    public static final String CODE = "wymiaryFloorSum";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public ParseGroup ownerGroup() {
        return ParseGroup.WYMIARY;
    }

    @Override
    public ParseGroup reparseGroup() {
        return ParseGroup.WYMIARY;
    }

    @Override
    public ValidationResult validate(ValidationContext ctx) {
        Optional<WymiaryData> data = ctx.data(ParseGroup.WYMIARY, WymiaryData.class);
        if (data.isEmpty()) {
            return ValidationResult.inputMissing(CODE, "WYMIARY");
        }
        BigDecimal declared = data.get().totals() == null ? null : data.get().totals().floorArea();
        if (declared == null) {
            return ValidationResult.inputMissing(CODE, "totals.floorArea");
        }
        BigDecimal actual = Figures.sum(data.get().rooms(), r -> r.metrics() == null ? null : r.metrics().floorArea());
        if (ctx.tolerances().quantityEqual(declared, actual)) {
            return ValidationResult.pass(CODE);
        }
        return ValidationResult.banded(CODE,
                List.of(new ValidationResult.Mismatch("floorArea", declared, actual, null)),
                ctx.tolerances(), Tolerances.Unit.QUANTITY);
    }
}

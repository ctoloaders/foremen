package com.foremen.service.gdriveimport.validate;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.MaterialsData;
import com.foremen.service.gdriveimport.parse.ParseModel.MaterialsSheet;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Per materials sheet: the sum of the rows' gross purchase against the sheet's sum row. Requirement 12.5. */
@Component
public class MaterialsTotal implements Validator {

    public static final String CODE = "materialsTotal";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public ParseGroup ownerGroup() {
        return ParseGroup.MATERIALS;
    }

    @Override
    public ParseGroup reparseGroup() {
        return ParseGroup.MATERIALS;
    }

    @Override
    public ValidationResult validate(ValidationContext ctx) {
        Optional<MaterialsData> data = ctx.data(ParseGroup.MATERIALS, MaterialsData.class);
        if (data.isEmpty()) {
            return ValidationResult.inputMissing(CODE, "MATERIALS");
        }
        List<ValidationResult.Mismatch> mismatches = new ArrayList<>();
        for (MaterialsSheet s : data.get().sheets()) {
            if (s.total() == null) {
                continue;
            }
            BigDecimal rows = Figures.sum(s.rows(), r -> r.purchaseGross());
            if (!ctx.tolerances().moneyEqual(s.total(), rows)) {
                mismatches.add(new ValidationResult.Mismatch(
                        "sheet:" + (s.sheet() != null ? s.sheet() : s.kind()), s.total(), rows, null));
            }
        }
        return ValidationResult.banded(CODE, mismatches, ctx.tolerances(), Tolerances.Unit.MONEY);
    }
}

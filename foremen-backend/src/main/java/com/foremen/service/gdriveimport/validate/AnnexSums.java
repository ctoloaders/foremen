package com.foremen.service.gdriveimport.validate;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.Annex;
import com.foremen.service.gdriveimport.parse.ParseModel.DodatkoweData;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Per active annex (TRUE checkbox): the declared block sum against the sum of its lines.
 * Requirements 6.9, 6.10.
 */
@Component
public class AnnexSums implements Validator {

    public static final String CODE = "annexSums";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public ParseGroup ownerGroup() {
        return ParseGroup.DODATKOWE;
    }

    @Override
    public ParseGroup reparseGroup() {
        return ParseGroup.DODATKOWE;
    }

    @Override
    public ValidationResult validate(ValidationContext ctx) {
        Optional<DodatkoweData> data = ctx.data(ParseGroup.DODATKOWE, DodatkoweData.class);
        if (data.isEmpty()) {
            return ValidationResult.inputMissing(CODE, "DODATKOWE");
        }
        List<ValidationResult.Mismatch> mismatches = new ArrayList<>();
        for (Annex a : data.get().annexes()) {
            if (!Boolean.TRUE.equals(a.active()) || a.declaredSum() == null) {
                continue;
            }
            BigDecimal lines = Figures.sum(a.lines(), l -> l.value());
            if (!ctx.tolerances().moneyEqual(a.declaredSum(), lines)) {
                mismatches.add(new ValidationResult.Mismatch("annex:" + a.no(), a.declaredSum(), lines, null));
            }
        }
        return ValidationResult.banded(CODE, mismatches, ctx.tolerances(), Tolerances.Unit.MONEY);
    }
}

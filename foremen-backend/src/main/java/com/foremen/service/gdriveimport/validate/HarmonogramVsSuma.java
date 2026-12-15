package com.foremen.service.gdriveimport.validate;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.HarmonogramPracData;
import com.foremen.service.gdriveimport.parse.ParseModel.ScheduleCategory;
import com.foremen.service.gdriveimport.parse.ParseModel.SumaCategory;
import com.foremen.service.gdriveimport.parse.ParseModel.SumaData;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Per category: the schedule contract value (or the total with changes) against {@code Suma.netto}.
 * Requirement 11.6.
 */
@Component
public class HarmonogramVsSuma implements Validator {

    public static final String CODE = "harmonogramVsSuma";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public ParseGroup ownerGroup() {
        return ParseGroup.HARMONOGRAM_PRAC;
    }

    @Override
    public ParseGroup reparseGroup() {
        return ParseGroup.HARMONOGRAM_PRAC;
    }

    @Override
    public ValidationResult validate(ValidationContext ctx) {
        Optional<HarmonogramPracData> data = ctx.data(ParseGroup.HARMONOGRAM_PRAC, HarmonogramPracData.class);
        if (data.isEmpty()) {
            return ValidationResult.inputMissing(CODE, "HARMONOGRAM_PRAC");
        }
        Optional<SumaData> suma = ctx.data(ParseGroup.SUMA, SumaData.class);
        if (suma.isEmpty()) {
            return ValidationResult.inputMissing(CODE, "SUMA");
        }
        Map<Integer, SumaCategory> byNo = new HashMap<>();
        suma.get().categories().forEach(c -> byNo.put(c.no(), c));

        List<ValidationResult.Mismatch> mismatches = new ArrayList<>();
        for (ScheduleCategory sc : data.get().categories()) {
            SumaCategory suc = byNo.get(sc.no());
            if (suc == null || suc.netto() == null) {
                continue;
            }
            BigDecimal contract = Figures.orZero(sc.contract());
            boolean ok = ctx.tolerances().moneyEqual(suc.netto(), contract)
                    || (sc.total() != null && ctx.tolerances().moneyEqual(suc.netto(), sc.total()));
            if (!ok) {
                mismatches.add(new ValidationResult.Mismatch("category:" + sc.no(), suc.netto(), contract, null));
            }
        }
        return ValidationResult.banded(CODE, mismatches, ctx.tolerances(), Tolerances.Unit.MONEY);
    }
}

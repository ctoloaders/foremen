package com.foremen.service.gdriveimport.validate;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaCategory;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaData;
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
 * Per category: the Oferta contract value (the sum of its lines when the category row is empty)
 * against {@code Suma.netto}. A match with the final value (contract plus changes) also passes.
 * Requirement 7.1.
 */
@Component
public class OfertaVsSumaCategories implements Validator {

    public static final String CODE = "ofertaVsSumaCategories";

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public ParseGroup ownerGroup() {
        return ParseGroup.OFERTA;
    }

    @Override
    public ParseGroup reparseGroup() {
        return ParseGroup.OFERTA;
    }

    @Override
    public ValidationResult validate(ValidationContext ctx) {
        Optional<OfertaData> oferta = ctx.data(ParseGroup.OFERTA, OfertaData.class);
        if (oferta.isEmpty()) {
            return ValidationResult.inputMissing(CODE, "OFERTA");
        }
        Optional<SumaData> suma = ctx.data(ParseGroup.SUMA, SumaData.class);
        if (suma.isEmpty()) {
            return ValidationResult.inputMissing(CODE, "SUMA");
        }
        Map<Integer, BigDecimal> lineSums = new HashMap<>();
        oferta.get().lines().forEach(l -> {
            if (l.category() != null && l.value() != null) {
                lineSums.merge(l.category(), l.value(), BigDecimal::add);
            }
        });
        Map<Integer, OfertaCategory> byNo = new HashMap<>();
        oferta.get().categories().forEach(c -> byNo.put(c.no(), c));

        List<ValidationResult.Mismatch> mismatches = new ArrayList<>();
        for (SumaCategory sc : suma.get().categories()) {
            if (sc.netto() == null) {
                continue;
            }
            OfertaCategory oc = byNo.get(sc.no());
            BigDecimal contract = oc != null && oc.contractValue() != null
                    ? oc.contractValue() : lineSums.getOrDefault(sc.no(), BigDecimal.ZERO);
            boolean ok = ctx.tolerances().moneyEqual(sc.netto(), contract)
                    || (oc != null && oc.finalValue() != null && ctx.tolerances().moneyEqual(sc.netto(), oc.finalValue()));
            if (!ok) {
                mismatches.add(new ValidationResult.Mismatch("category:" + sc.no(), sc.netto(), contract,
                        oc != null ? oc.row() : sc.row()));
            }
        }
        return ValidationResult.banded(CODE, mismatches, ctx.tolerances(), Tolerances.Unit.MONEY);
    }
}

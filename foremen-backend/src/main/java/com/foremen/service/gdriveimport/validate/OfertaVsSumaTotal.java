package com.foremen.service.gdriveimport.validate;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.Annex;
import com.foremen.service.gdriveimport.parse.ParseModel.DodatkoweData;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaData;
import com.foremen.service.gdriveimport.parse.ParseModel.SumaData;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Oferta contract total and the sum of its lines against {@code Suma.netto} minus the sums of the
 * active annexes (Suma includes them, Oferta does not). Requirement 7.1.
 */
@Component
public class OfertaVsSumaTotal implements Validator {

    public static final String CODE = "ofertaVsSumaTotal";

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
        if (suma.isEmpty() || suma.get().netto() == null) {
            return ValidationResult.inputMissing(CODE, "SUMA");
        }
        BigDecimal annexes = ctx.data(ParseGroup.DODATKOWE, DodatkoweData.class)
                .map(OfertaVsSumaTotal::activeAnnexSum).orElse(BigDecimal.ZERO);
        BigDecimal expected = suma.get().netto().subtract(annexes);

        List<ValidationResult.Mismatch> mismatches = new ArrayList<>();
        BigDecimal contractTotal = oferta.get().contractTotal();
        if (contractTotal != null && !ctx.tolerances().moneyEqual(expected, contractTotal)) {
            mismatches.add(new ValidationResult.Mismatch("contractTotal", expected, contractTotal, null));
        }
        BigDecimal linesSum = Figures.sum(oferta.get().lines(), l -> l.value());
        if (!ctx.tolerances().moneyEqual(expected, linesSum)) {
            mismatches.add(new ValidationResult.Mismatch("linesSum", expected, linesSum, null));
        }
        return ValidationResult.banded(CODE, mismatches, ctx.tolerances(), Tolerances.Unit.MONEY);
    }

    /** Sum of the annexes with a TRUE checkbox: declared sum, else the sum of the lines. */
    public static BigDecimal activeAnnexSum(DodatkoweData data) {
        BigDecimal total = BigDecimal.ZERO;
        for (Annex a : data.annexes()) {
            if (Boolean.TRUE.equals(a.active())) {
                total = total.add(a.declaredSum() != null ? a.declaredSum() : Figures.sum(a.lines(), l -> l.value()));
            }
        }
        return total;
    }
}

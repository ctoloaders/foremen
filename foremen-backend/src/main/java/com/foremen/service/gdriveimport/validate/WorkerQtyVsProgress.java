package com.foremen.service.gdriveimport.validate;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaData;
import com.foremen.service.gdriveimport.parse.ParseModel.OfertaLine;
import com.foremen.service.gdriveimport.parse.ParseModel.WorkersData;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Per work (matched by its Russian name): the quantity the workers did against the Oferta progress
 * quantity. Never FAIL and never triggers a re-parse; a difference is a warning for the manager.
 * Requirement 10.6.
 */
@Component
public class WorkerQtyVsProgress implements Validator {

    public static final String CODE = "workerQtyVsProgress";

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
        return null;
    }

    @Override
    public ValidationResult validate(ValidationContext ctx) {
        Optional<WorkersData> workers = ctx.data(ParseGroup.WORKERS, WorkersData.class);
        if (workers.isEmpty()) {
            return ValidationResult.inputMissing(CODE, "WORKERS");
        }
        Optional<OfertaData> oferta = ctx.data(ParseGroup.OFERTA, OfertaData.class);
        if (oferta.isEmpty()) {
            return ValidationResult.inputMissing(CODE, "OFERTA");
        }
        Map<String, BigDecimal> done = new HashMap<>();
        workers.get().workers().forEach(w -> w.lines().forEach(l -> {
            if (l.qty() != null && !Figures.norm(l.nameRu()).isEmpty()) {
                done.merge(Figures.norm(l.nameRu()), l.qty(), BigDecimal::add);
            }
        }));
        Map<String, BigDecimal> progress = new HashMap<>();
        Map<String, Integer> rows = new HashMap<>();
        for (OfertaLine l : oferta.get().lines()) {
            String key = Figures.norm(l.nameRu());
            if (!key.isEmpty() && l.progressQty() != null) {
                progress.merge(key, l.progressQty(), BigDecimal::add);
                rows.putIfAbsent(key, l.row());
            }
        }
        List<ValidationResult.Mismatch> mismatches = new ArrayList<>();
        progress.forEach((key, expected) -> {
            BigDecimal actual = done.get(key);
            if (actual != null && !ctx.tolerances().quantityEqual(expected, actual)) {
                mismatches.add(new ValidationResult.Mismatch("work:" + key, expected, actual, rows.get(key)));
            }
        });
        mismatches.sort(Comparator.comparing(ValidationResult.Mismatch::subject));
        return ValidationResult.of(CODE, ValidationStatus.WARN, mismatches);
    }
}

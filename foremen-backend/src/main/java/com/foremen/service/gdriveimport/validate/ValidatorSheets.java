package com.foremen.service.gdriveimport.validate;

import java.util.Map;

/**
 * FOR-05-04c (design F3) - the workbook sheet a validator reports its minor-deviation entries against.
 * A validator that is not listed reports against its own code.
 */
public final class ValidatorSheets {

    private static final Map<String, String> SHEETS = Map.of(
            OfertaVsSumaTotal.CODE, "Oferta",
            OfertaVsSumaCategories.CODE, "Oferta",
            WymiaryFloorSum.CODE, "Wymiary",
            WorkerSheetTotals.CODE, "Lista pracowników",
            HarmonogramVsSuma.CODE, "Harmonogram prac",
            AnnexSums.CODE, "Dodatkowe",
            RozliczenieTotals.CODE, "Rozliczenie",
            MaterialsTotal.CODE, "Materiały");

    private ValidatorSheets() {
    }

    public static String sheetOf(String validatorCode) {
        return SHEETS.getOrDefault(validatorCode, validatorCode);
    }
}

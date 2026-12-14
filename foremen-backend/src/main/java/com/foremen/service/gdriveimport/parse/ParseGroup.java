package com.foremen.service.gdriveimport.parse;

/**
 * FOR-05-04b (design B3) - parser groups. {@link #code()} is the value of {@code --group} of
 * {@code run.py} and of the {@code group} field of the envelope; {@link #dataType()} is the record
 * that the {@code data} object is read into.
 */
public enum ParseGroup {
    WYMIARY(ParseModel.WymiaryData.class),
    SUMA(ParseModel.SumaData.class),
    OFERTA(ParseModel.OfertaData.class),
    DODATKOWE(ParseModel.DodatkoweData.class),
    HARMONOGRAM_PRAC(ParseModel.HarmonogramPracData.class),
    WORKERS(ParseModel.WorkersData.class),
    MATERIALS(ParseModel.MaterialsData.class),
    ROZLICZENIE(ParseModel.RozliczenieData.class),
    DOSTAW(ParseModel.DostawData.class);

    private final Class<? extends ParseModel.ParseData> dataType;

    ParseGroup(Class<? extends ParseModel.ParseData> dataType) {
        this.dataType = dataType;
    }

    public String code() {
        return name();
    }

    public Class<? extends ParseModel.ParseData> dataType() {
        return dataType;
    }
}

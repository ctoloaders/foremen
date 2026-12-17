package com.foremen.service.gdriveimport.parse;

import com.foremen.service.gdriveimport.parse.ParseModel.DostawData;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** FOR-05-04d task 4.1: the planned-materials list of the DOSTAW result reaches the Java model. */
class ParseResultReaderPlannedMaterialsTest {

    private static String envelope(String dataJson) {
        return "{\"group\":\"DOSTAW\",\"version\":1,\"ok\":true,\"diagnostics\":[],\"data\":" + dataJson + "}";
    }

    @Test
    void readsPlannedMaterialsBlock() {
        String json = envelope("{\"layout\":\"B\",\"rows\":[],\"skippedRows\":1,\"plannedMaterials\":["
                + "{\"room\":\"laz2\",\"materialType\":\"Płytka A\",\"category\":\"Płytki\",\"quantity\":4.5,"
                + "\"unit\":\"m2\",\"comment\":\"wybrać\",\"link\":null,\"row\":58}]}");

        DostawData data = ParseResultReader.read(ParseGroup.DOSTAW, json).dataAs(DostawData.class);

        assertThat(data.plannedMaterials()).hasSize(1);
        ParseModel.PlannedMaterialRow p = data.plannedMaterials().get(0);
        assertThat(p.room()).isEqualTo("laz2");
        assertThat(p.materialType()).isEqualTo("Płytka A");
        assertThat(p.category()).isEqualTo("Płytki");
        assertThat(p.quantity()).isEqualByComparingTo(new BigDecimal("4.5"));
        assertThat(p.unit()).isEqualTo("m2");
        assertThat(p.comment()).isEqualTo("wybrać");
        assertThat(p.link()).isNull();
        assertThat(p.row()).isEqualTo(58);
    }

    @Test
    void missingBlockGivesEmptyList() {
        DostawData data = ParseResultReader.read(ParseGroup.DOSTAW,
                envelope("{\"layout\":\"A\",\"rows\":[],\"skippedRows\":0}")).dataAs(DostawData.class);

        assertThat(data.plannedMaterials()).isEmpty();
    }
}

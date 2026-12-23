package com.foremen.service.procurement.proforma;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.foremen.service.procurement.proforma.ProformaPurchaseRowsBuilder.Input;
import com.foremen.service.procurement.proforma.ProformaPurchaseRowsBuilder.Result;
import com.foremen.service.procurement.proforma.ProformaPurchaseRowsBuilder.Source;

/** FOR-06-14 (R2.2, R2.3, R2.5, R2.8, R3.4, R3.7, R3.13). Vectors are shared with the frontend helper. */
class ProformaPurchaseRowsBuilderTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void sharedVectors() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/proforma-purchase-rows-vectors.json")) {
            JsonNode vectors = MAPPER.readTree(in);
            for (JsonNode v : vectors) {
                List<Source> sources = new ArrayList<>();
                for (JsonNode s : v.get("sources")) {
                    sources.add(new Source(s.get("id").asLong(), LocalDate.parse(s.get("day").asText()), "item",
                            new BigDecimal(s.get("qty").asText()), "szt.",
                            new BigDecimal(s.get("purchaseGross").asText()),
                            s.get("override").isNull() ? null : new BigDecimal(s.get("override").asText())));
                }
                Map<LocalDate, BigDecimal> days = new HashMap<>();
                v.get("dayOverrides").fields().forEachRemaining(
                        e -> days.put(LocalDate.parse(e.getKey()), new BigDecimal(e.getValue().asText())));
                Result r = ProformaPurchaseRowsBuilder.build(new Input(
                        ProformaPurchaseMode.valueOf(v.get("mode").asText()),
                        new BigDecimal(v.get("markup").asText()), new BigDecimal(v.get("vat").asText()),
                        sources, days));

                String name = v.get("name").asText();
                JsonNode rows = v.get("rows");
                assertThat(r.rows()).as(name).hasSize(rows.size());
                for (int i = 0; i < rows.size(); i++) {
                    JsonNode e = rows.get(i);
                    var row = r.rows().get(i);
                    assertThat(row.gross()).as(name + " gross " + i).isEqualByComparingTo(e.get("gross").asText());
                    assertThat(row.net()).as(name + " net " + i).isEqualByComparingTo(e.get("net").asText());
                    assertThat(row.vat()).as(name + " vat " + i).isEqualByComparingTo(e.get("vat").asText());
                    assertThat(row.edited()).as(name + " edited " + i).isEqualTo(e.get("edited").asBoolean());
                    List<Long> ids = new ArrayList<>();
                    e.get("ids").forEach(n -> ids.add(n.asLong()));
                    assertThat(row.sourceLineIds()).as(name + " ids " + i).isEqualTo(ids);
                    if (e.has("qty")) {
                        assertThat(row.quantity()).as(name + " qty " + i).isEqualByComparingTo(e.get("qty").asText());
                    }
                }
                JsonNode t = v.get("totals");
                assertThat(r.totals().net()).as(name + " total net").isEqualByComparingTo(t.get("net").asText());
                assertThat(r.totals().vat()).as(name + " total vat").isEqualByComparingTo(t.get("vat").asText());
                assertThat(r.totals().gross()).as(name + " total gross").isEqualByComparingTo(t.get("gross").asText());
            }
        }
    }

    @Test
    void markupChangeKeepsOverride() {
        Source edited = new Source(1L, LocalDate.of(2026, 3, 2), "a", BigDecimal.ONE, "szt.",
                new BigDecimal("100"), new BigDecimal("150"));
        for (String m : List.of("0", "25")) {
            Result r = ProformaPurchaseRowsBuilder.build(new Input(ProformaPurchaseMode.LINE, new BigDecimal(m),
                    new BigDecimal("8"), List.of(edited), Map.of()));
            assertThat(r.rows().get(0).gross()).isEqualByComparingTo("150.00");
        }
    }

    @Test
    void negativeMarkupRejected() {
        assertThatThrownBy(() -> ProformaPurchaseRowsBuilder.build(new Input(ProformaPurchaseMode.LINE,
                new BigDecimal("-1"), new BigDecimal("8"), List.of(), Map.of())))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

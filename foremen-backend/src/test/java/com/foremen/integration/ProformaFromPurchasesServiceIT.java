package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import com.foremen.dao.model.ClientProformaEntity;
import com.foremen.dao.model.MatchStatus;
import com.foremen.dao.model.MatchTier;
import com.foremen.dao.model.ProcessingStatus;
import com.foremen.dao.model.ProcurementDocumentEntity;
import com.foremen.dao.model.ProcurementLineEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.UserEntity;

/**
 * FOR-06-14 task 2.4 - {@code ProformaFromPurchasesService} through the real endpoints: new draft, add to a
 * draft with the Day_Mode reset, markup and target validation, double invoicing, the drafts list.
 *
 * <p>Repeatability: a fresh project and fresh documents per test instance (per-run id), nothing shared.
 */
class ProformaFromPurchasesServiceIT extends CompanyProcurementItBase {

    private static final String ADMIN = "ADMIN";

    /** A line of {@code lineTotal} on a document uploaded {@code daysAgo} days ago (project time zone aside). */
    private long line(long projectId, int daysAgo, String lineTotal) {
        UserEntity uploader = user(ADMIN);
        return tx().execute(s -> {
            ProcurementDocumentEntity d = new ProcurementDocumentEntity();
            d.setProject(entityManager.getReference(ProjectEntity.class, projectId));
            d.setUploadedBy(entityManager.getReference(UserEntity.class, uploader.getId()));
            d.setRawObjectKey("it/raw-" + UUID.randomUUID());
            d.setSourceMimeType("image/png");
            d.setStatus(ProcessingStatus.PARSED);
            d.setSupplierName("S " + runId);
            d.setUploadedAt(OffsetDateTime.now(com.foremen.service.procurement.PurchaseRequestOverdue.ZONE).minusDays(daysAgo).withHour(12));
            entityManager.persist(d);
            ProcurementLineEntity l = new ProcurementLineEntity();
            l.setDocument(d);
            l.setLineNo(1);
            l.setRawName("Cement " + runId);
            l.setQuantity(new BigDecimal("2"));
            l.setUnitHint("szt");
            l.setLineTotal(lineTotal == null ? null : new BigDecimal(lineTotal));
            l.setMatchTier(MatchTier.NONE);
            l.setMatchStatus(MatchStatus.UNMATCHED);
            entityManager.persist(l);
            entityManager.flush();
            return l.getId();
        });
    }

    private MvcResult send(long projectId, String body, int expected) throws Exception {
        return mockMvc.perform(post("/api/projects/" + projectId + "/proformas/from-purchases")
                        .header("Authorization", bearer(ADMIN)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(expected)).andReturn();
    }

    private static String ids(long... ids) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < ids.length; i++) {
            sb.append(i == 0 ? "" : ",").append(ids[i]);
        }
        return sb.append("]").toString();
    }

    private long proformaId(MvcResult r) throws Exception {
        String body = r.getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.<Number>read(body, "$.proformaId").longValue();
    }

    private Object[] state(long proformaId) {
        return tx().execute(s -> {
            ClientProformaEntity p = entityManager.find(ClientProformaEntity.class, proformaId);
            Number rows = (Number) entityManager.createNativeQuery(
                    "SELECT COUNT(*) FROM client_proforma_lines WHERE proforma_id = " + proformaId).getSingleResult();
            return new Object[] {p.getType().name(), p.getPurchaseMode().name(), p.getTotalGross(), rows.intValue()};
        });
    }

    private Long mark(long lineId) {
        return tx().execute(s -> entityManager.find(ProcurementLineEntity.class, lineId).getClientProformaId());
    }

    @Test
    void newLineModeDraftMarksLinesAndBuildsRowsWithMarkup() throws Exception {
        long project = createActiveProject("pf-line");
        long a = line(project, 0, "100.00");
        long b = line(project, 1, "50.00");
        MvcResult r = send(project, "{\"procurementLineIds\":" + ids(a, b)
                + ",\"mode\":\"LINE\",\"markupPercent\":10}", 200);
        long id = proformaId(r);
        Object[] st = state(id);
        assertThat(st[0]).isEqualTo("CONSTRUCTION_MATERIALS");
        assertThat(st[1]).isEqualTo("LINE");
        assertThat((BigDecimal) st[2]).isEqualByComparingTo("165.00");
        assertThat(st[3]).isEqualTo(2);
        assertThat(mark(a)).isEqualTo(id);
        assertThat(mark(b)).isEqualTo(id);

        // double invoicing is rejected and changes nothing
        long c = line(project, 0, "10.00");
        send(project, "{\"procurementLineIds\":" + ids(a, c) + "}", 409);
        assertThat(mark(c)).isNull();
    }

    @Test
    void addToDayDraftResetsEditedDayPriceAndKeepsSettings() throws Exception {
        long project = createActiveProject("pf-day");
        long a = line(project, 0, "100.00");
        MvcResult created = send(project, "{\"procurementLineIds\":" + ids(a) + ",\"mode\":\"DAY\","
                + "\"markupPercent\":5,\"days\":[{\"day\":\"" + java.time.LocalDate.now(
                        com.foremen.service.procurement.PurchaseRequestOverdue.ZONE) + "\",\"clientGross\":999}]}", 200);
        long id = proformaId(created);
        assertThat((BigDecimal) state(id)[2]).isEqualByComparingTo("999.00");

        long sameDay = line(project, 0, "20.00");
        long otherDay = line(project, 3, "30.00");
        MvcResult added = send(project, "{\"targetProformaId\":" + id + ",\"procurementLineIds\":"
                + ids(sameDay, otherDay) + ",\"markupPercent\":50}", 200);
        assertThat(added.getResponse().getContentAsString()).contains("\"resetDays\":[\""
                + java.time.LocalDate.now(com.foremen.service.procurement.PurchaseRequestOverdue.ZONE) + "\"]");
        Object[] st = state(id);
        assertThat(st[1]).isEqualTo("DAY");
        assertThat(st[3]).isEqualTo(2);
        // markup 5% kept (request markup ignored for an existing draft): (100 + 20) * 1.05 + 30 * 1.05
        assertThat((BigDecimal) st[2]).isEqualByComparingTo("157.50");

        mockMvc.perform(get("/api/projects/" + project + "/proformas/materials-drafts")
                        .header("Authorization", bearer(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(id))
                .andExpect(jsonPath("$[0].linesCount").value(2));
    }

    private MvcResult put(long projectId, long proformaId, String body, int expected) throws Exception {
        return mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/projects/" + projectId + "/proformas/" + proformaId + "/purchases-draft")
                        .header("Authorization", bearer(ADMIN)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(expected)).andReturn();
    }

    @Test
    void editorPutRemovesLineKeepsOverrideOnMarkupChangeAndSwitchesMode() throws Exception {
        long project = createActiveProject("pf-edit");
        long a = line(project, 0, "100.00");
        long b = line(project, 1, "50.00");
        long id = proformaId(send(project, "{\"procurementLineIds\":" + ids(a, b) + ",\"mode\":\"LINE\"}", 200));
        // markup 10%: a edited to 200, b default 55 -> 255; VAT stays
        put(project, id, "{\"mode\":\"LINE\",\"markupPercent\":10,\"lines\":[{\"procurementLineId\":" + a
                + ",\"clientGross\":200},{\"procurementLineId\":" + b + ",\"clientGross\":null}],\"days\":[]}", 200);
        assertThat((BigDecimal) state(id)[2]).isEqualByComparingTo("255.00");
        // markup change keeps the override of a, recalculates b: 200 + 60
        put(project, id, "{\"mode\":\"LINE\",\"markupPercent\":20,\"lines\":[{\"procurementLineId\":" + a
                + ",\"clientGross\":200},{\"procurementLineId\":" + b + ",\"clientGross\":null}],\"days\":[]}", 200);
        assertThat((BigDecimal) state(id)[2]).isEqualByComparingTo("260.00");
        // remove b: it loses the mark and becomes selectable again
        put(project, id, "{\"mode\":\"LINE\",\"markupPercent\":20,\"lines\":[{\"procurementLineId\":" + a
                + ",\"clientGross\":200}],\"days\":[]}", 200);
        assertThat(mark(b)).isNull();
        assertThat(mark(a)).isEqualTo(id);
        Object[] st = state(id);
        assertThat((BigDecimal) st[2]).isEqualByComparingTo("200.00");
        assertThat(st[3]).isEqualTo(1);
        long again = proformaId(send(project, "{\"procurementLineIds\":" + ids(b) + "}", 200));
        assertThat(mark(b)).isEqualTo(again);
        // mode switch to DAY, day price 300
        put(project, id, "{\"mode\":\"DAY\",\"markupPercent\":20,\"lines\":[{\"procurementLineId\":" + a
                + ",\"clientGross\":null}],\"days\":[{\"day\":\"" + java.time.LocalDate.now(
                        com.foremen.service.procurement.PurchaseRequestOverdue.ZONE) + "\",\"clientGross\":300}]}", 200);
        assertThat(state(id)[1]).isEqualTo("DAY");
        assertThat((BigDecimal) state(id)[2]).isEqualByComparingTo("300.00");
        // rejections change nothing
        put(project, id, "{\"mode\":\"DAY\",\"markupPercent\":-1,\"lines\":[{\"procurementLineId\":" + a + "}]}", 400);
        put(project, id, "{\"mode\":\"DAY\",\"lines\":[{\"procurementLineId\":" + b + "}]}", 400);
        put(project, id, "{\"mode\":\"DAY\",\"lines\":[]}", 400);
        assertThat(mark(a)).isEqualTo(id);
    }

    @Test
    void rejectsNegativeMarkupAndPositionsTargetAndEmptySelection() throws Exception {
        long project = createActiveProject("pf-bad");
        long a = line(project, 0, "100.00");
        send(project, "{\"procurementLineIds\":" + ids(a) + ",\"markupPercent\":-1}", 400);
        send(project, "{\"procurementLineIds\":" + ids(a) + ",\"markupPercent\":1.234}", 400);
        send(project, "{\"procurementLineIds\":[]}", 400);
        send(project, "{\"procurementLineIds\":" + ids(a) + ",\"deliveryNet\":10}", 400);
        assertThat(mark(a)).isNull();

        long positionsDraft = tx().execute(s -> {
            ClientProformaEntity p = new ClientProformaEntity();
            p.setProject(entityManager.getReference(ProjectEntity.class, project));
            entityManager.persist(p);
            entityManager.flush();
            return p.getId();
        });
        send(project, "{\"targetProformaId\":" + positionsDraft + ",\"procurementLineIds\":" + ids(a) + "}", 409);
        assertThat(mark(a)).isNull();

        long other = createActiveProject("pf-other");
        long foreign = line(other, 0, "5.00");
        send(project, "{\"procurementLineIds\":" + ids(foreign) + "}", 400);
    }
}

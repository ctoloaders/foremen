package com.foremen.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import com.foremen.dao.CompanyProfileDao;
import com.foremen.dao.model.ClientProformaEntity;
import com.foremen.dao.model.CompanyProfileEntity;
import com.foremen.dao.model.MatchStatus;
import com.foremen.dao.model.MatchTier;
import com.foremen.dao.model.ProcessingStatus;
import com.foremen.dao.model.ProcurementDocumentEntity;
import com.foremen.dao.model.ProcurementLineEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.procurement.PurchaseRequestOverdue;
import com.jayway.jsonpath.JsonPath;

/**
 * FOR-06-14 task 2.7 - lifecycle of a Materials_Draft through the real endpoints: the staff read model
 * (type, purchase draft, line kind), type purity, issue freeze, cancel and delete clearing the purchase marks.
 *
 * <p>Repeatability: a fresh project and fresh documents per test instance (per-run id), nothing shared.
 */
class ProformaFromPurchasesLifecycleIT extends CompanyProcurementItBase {

    private static final String ADMIN = "ADMIN";

    @Autowired private CompanyProfileDao companyProfileDao;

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
            d.setUploadedAt(OffsetDateTime.now(PurchaseRequestOverdue.ZONE).minusDays(daysAgo).withHour(12));
            entityManager.persist(d);
            ProcurementLineEntity l = new ProcurementLineEntity();
            l.setDocument(d);
            l.setLineNo(1);
            l.setRawName("Cement " + runId);
            l.setQuantity(new BigDecimal("2"));
            l.setUnitHint("szt");
            l.setLineTotal(new BigDecimal(lineTotal));
            l.setMatchTier(MatchTier.NONE);
            l.setMatchStatus(MatchStatus.UNMATCHED);
            entityManager.persist(l);
            entityManager.flush();
            return l.getId();
        });
    }

    private void ensureCompanyProfile() {
        tx().executeWithoutResult(s -> {
            CompanyProfileEntity p = companyProfileDao.count() > 0
                    ? companyProfileDao.findAll().iterator().next() : new CompanyProfileEntity();
            if (p.getBankAccount() == null || p.getBankAccount().isBlank()) {
                p.setFullName("Foremen Test Sp. z o.o.");
                p.setRegisteredAddress("ul. Testowa 1, Warszawa");
                p.setNip("5252525252");
                p.setBankAccount("PL61109010140000071219812874");
                companyProfileDao.save(p);
            }
        });
    }

    private MvcResult create(long projectId, String body, int expected) throws Exception {
        return mockMvc.perform(post("/api/projects/" + projectId + "/proformas/from-purchases")
                        .header("Authorization", bearer(ADMIN)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is(expected)).andReturn();
    }

    private static long num(MvcResult r, String path) throws Exception {
        return JsonPath.<Number>read(r.getResponse().getContentAsString(), path).longValue();
    }

    private Long mark(long lineId) {
        return tx().execute(s -> entityManager.find(ProcurementLineEntity.class, lineId).getClientProformaId());
    }

    private long count(String table, String column, long proformaId) {
        return ((Number) tx().execute(s -> entityManager.createNativeQuery(
                "SELECT COUNT(*) FROM " + table + " WHERE " + column + " = " + proformaId).getSingleResult()))
                .longValue();
    }

    private static String today() {
        return LocalDate.now(PurchaseRequestOverdue.ZONE).toString();
    }

    @Test
    void readModelExposesTypeLineKindAndPurchaseDraft() throws Exception {
        long project = createActiveProject("pf-read");
        long a = line(project, 0, "100.00");
        long b = line(project, 1, "50.00");
        MvcResult r = create(project, "{\"procurementLineIds\":[" + a + "," + b + "],\"mode\":\"LINE\","
                + "\"markupPercent\":10,\"lines\":[{\"procurementLineId\":" + a + ",\"clientGross\":200}]}", 200);
        long paymentId = num(r, "$.paymentId");
        mockMvc.perform(get("/api/client-payments/" + paymentId).header("Authorization", bearer(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.proforma.type").value("CONSTRUCTION_MATERIALS"))
                .andExpect(jsonPath("$.proforma.lines.length()").value(2))
                .andExpect(jsonPath("$.proforma.lines[0].kind").value("PURCHASE"))
                .andExpect(jsonPath("$.proforma.purchaseDraft.mode").value("LINE"))
                .andExpect(jsonPath("$.proforma.purchaseDraft.markupPercent").value(10.0))
                .andExpect(jsonPath("$.proforma.purchaseDraft.vatRateId").isNumber())
                .andExpect(jsonPath("$.proforma.purchaseDraft.sources.length()").value(2))
                .andExpect(jsonPath("$.proforma.purchaseDraft.sources[0].procurementLineId").value(a))
                .andExpect(jsonPath("$.proforma.purchaseDraft.sources[0].clientGrossOverride").value(200.0))
                .andExpect(jsonPath("$.proforma.purchaseDraft.sources[0].purchaseGross").value(100.0))
                .andExpect(jsonPath("$.proforma.purchaseDraft.sources[0].day").value(today()))
                .andExpect(jsonPath("$.proforma.purchaseDraft.sources[0].unitName").value("szt"))
                .andExpect(jsonPath("$.proforma.purchaseDraft.sources[1].clientGrossOverride").doesNotExist())
                .andExpect(jsonPath("$.proforma.purchaseDraft.dayOverrides.length()").value(0));

        long c = line(project, 0, "30.00");
        MvcResult day = create(project, "{\"procurementLineIds\":[" + c + "],\"mode\":\"DAY\",\"days\":[{\"day\":\""
                + today() + "\",\"clientGross\":77}]}", 200);
        mockMvc.perform(get("/api/client-payments/" + num(day, "$.paymentId"))
                        .header("Authorization", bearer(ADMIN)))
                .andExpect(jsonPath("$.proforma.lines[0].kind").value("PURCHASE_DAY"))
                .andExpect(jsonPath("$.proforma.purchaseDraft.mode").value("DAY"))
                .andExpect(jsonPath("$.proforma.purchaseDraft.dayOverrides[0].day").value(today()))
                .andExpect(jsonPath("$.proforma.purchaseDraft.dayOverrides[0].clientGross").value(77.0));
    }

    @Test
    void positionsEditorRejectsMaterialsDraftAndPositionsDraftIsNotAListedTarget() throws Exception {
        long project = createActiveProject("pf-type");
        long a = line(project, 0, "100.00");
        MvcResult r = create(project, "{\"procurementLineIds\":[" + a + "]}", 200);
        long paymentId = num(r, "$.paymentId");
        // type purity: the FOR-11-03 positions editor refuses a CONSTRUCTION_MATERIALS draft
        mockMvc.perform(put("/api/client-payments/" + paymentId).header("Authorization", bearer(ADMIN))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"x\"}"))
                .andExpect(status().isConflict())
                .andExpect(content().string(containsString("error.proforma.type.notPositions")));
        // a POSITIONS draft is not offered as a target, a materials draft is
        tx().executeWithoutResult(s -> {
            ClientProformaEntity p = new ClientProformaEntity();
            p.setProject(entityManager.getReference(ProjectEntity.class, project));
            entityManager.persist(p);
        });
        mockMvc.perform(get("/api/projects/" + project + "/proformas/materials-drafts")
                        .header("Authorization", bearer(ADMIN)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(num(r, "$.proformaId")));
    }

    @Test
    void issueFreezesRowsAndCancelReleasesTheMarks() throws Exception {
        ensureCompanyProfile();
        long project = createActiveProject("pf-issue");
        long a = line(project, 0, "100.00");
        long b = line(project, 1, "50.00");
        MvcResult r = create(project, "{\"procurementLineIds\":[" + a + "," + b + "],\"mode\":\"LINE\"}", 200);
        long id = num(r, "$.proformaId");
        long paymentId = num(r, "$.paymentId");

        mockMvc.perform(post("/api/client-payments/" + paymentId + "/issue").header("Authorization", bearer(ADMIN))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"language\":\"pl\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ISSUED"));
        // rows are frozen as built, the sources keep their marks
        assertThat(count("client_proforma_lines", "proforma_id", id)).isEqualTo(2);
        assertThat(mark(a)).isEqualTo(id);
        assertThat(mark(b)).isEqualTo(id);

        // the editor and the add path answer targetNotDraft and change nothing
        mockMvc.perform(put("/api/projects/" + project + "/proformas/" + id + "/purchases-draft")
                        .header("Authorization", bearer(ADMIN)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"LINE\",\"markupPercent\":5,\"lines\":[{\"procurementLineId\":" + a
                                + "}]}"))
                .andExpect(status().isConflict())
                .andExpect(content().string(containsString("error.proforma.targetNotDraft")));
        long extra = line(project, 0, "10.00");
        mockMvc.perform(post("/api/projects/" + project + "/proformas/from-purchases")
                        .header("Authorization", bearer(ADMIN)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetProformaId\":" + id + ",\"procurementLineIds\":[" + extra + "]}"))
                .andExpect(status().isConflict())
                .andExpect(content().string(containsString("error.proforma.targetNotDraft")));
        assertThat(mark(extra)).isNull();
        assertThat(mark(b)).isEqualTo(id);
        assertThat(count("client_proforma_lines", "proforma_id", id)).isEqualTo(2);
        mockMvc.perform(get("/api/projects/" + project + "/proformas/materials-drafts")
                        .header("Authorization", bearer(ADMIN)))
                .andExpect(jsonPath("$.length()").value(0));

        // cancelling the issued proforma needs a reason and releases every source line
        mockMvc.perform(post("/api/client-payments/" + paymentId + "/cancel")
                        .header("Authorization", bearer(ADMIN)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"client changed mind\"}"))
                .andExpect(status().isOk());
        assertThat(mark(a)).isNull();
        assertThat(mark(b)).isNull();
        assertThat(count("client_proforma_purchases", "proforma_id", id)).isZero();
        // the released lines are selectable again
        create(project, "{\"procurementLineIds\":[" + a + "," + b + "]}", 200);
    }

    @Test
    void cancelDraftAndDeleteDraftClearMarksSourcesAndDayOverrides() throws Exception {
        long project = createActiveProject("pf-clear");
        long a = line(project, 0, "100.00");
        MvcResult r = create(project, "{\"procurementLineIds\":[" + a + "],\"mode\":\"DAY\",\"days\":[{\"day\":\""
                + today() + "\",\"clientGross\":500}]}", 200);
        long id = num(r, "$.proformaId");
        long paymentId = num(r, "$.paymentId");
        assertThat(count("client_proforma_purchase_days", "proforma_id", id)).isEqualTo(1);

        // delete of the draft
        mockMvc.perform(delete("/api/client-payments/" + paymentId).header("Authorization", bearer(ADMIN)))
                .andExpect(status().isNoContent());
        assertThat(mark(a)).isNull();
        assertThat(count("client_proforma_purchases", "proforma_id", id)).isZero();
        assertThat(count("client_proforma_purchase_days", "proforma_id", id)).isZero();

        // cancel of a draft needs no reason
        MvcResult again = create(project, "{\"procurementLineIds\":[" + a + "],\"mode\":\"DAY\",\"days\":[{\"day\":\""
                + today() + "\",\"clientGross\":500}]}", 200);
        long id2 = num(again, "$.proformaId");
        assertThat(mark(a)).isEqualTo(id2);
        mockMvc.perform(post("/api/client-payments/" + num(again, "$.paymentId") + "/cancel")
                        .header("Authorization", bearer(ADMIN)).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk());
        assertThat(mark(a)).isNull();
        assertThat(count("client_proforma_purchases", "proforma_id", id2)).isZero();
        assertThat(count("client_proforma_purchase_days", "proforma_id", id2)).isZero();
    }
}

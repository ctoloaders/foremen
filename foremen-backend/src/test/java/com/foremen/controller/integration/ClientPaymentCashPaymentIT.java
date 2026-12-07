package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.foremen.dao.model.ClientProformaEntity;
import com.foremen.dao.model.OperationEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.ResourceEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.service.procurement.proforma.ProformaPaidEvent;
import com.foremen.service.procurement.proforma.ProformaStatus;

/**
 * FOR-11-07 task 2.4: {@code POST /api/client-payments/{id}/cash-payments} and {@code .../{cashId}/void}
 * through MockMvc against a real PostgreSQL: roles, error codes, status derivation, and
 * {@link ProformaPaidEvent} fired once.
 *
 * <p>Repeatability: unique per-run data inside the rolled-back transaction of the base class.
 *
 * <p>Validates: Requirements 4.3, 4.4, 13.2, 15.1
 */
@RecordApplicationEvents
class ClientPaymentCashPaymentIT extends ProcurementIntegrationTestBase {

    private static final String URL = "/api/client-payments";

    @Autowired
    private ApplicationEvents events;

    private ProjectEntity project;
    private RequestPostProcessor admin;
    private ClientProformaEntity proforma;

    @BeforeEach
    void seed() {
        ResourceEntity cp = resource("CLIENT_PAYMENTS");
        OperationEntity create = operation("CREATE");
        OperationEntity read = operation("READ");
        OperationEntity update = operation("UPDATE");
        OperationEntity delete = operation("DELETE");
        grant("MANAGER", cp, create, read, update, delete);
        grant("FINANCIER", cp, create, read, update, delete);
        grant("FOREMAN", cp, read);
        grant("BUYER", cp, read);
        grant("CLIENT", cp, read);
        role("FINANCIER");
        em.flush();
        for (String code : List.of("MANAGER", "FINANCIER", "FOREMAN", "BUYER", "CLIENT")) {
            permissionCache.invalidate(code);
        }
        project = project(ProjectStatus.ACTIVE);
        admin = as(user("ADMIN"), "ADMIN");
        proforma = issued("200.00");
        em.flush();
        em.clear();
    }

    @Test
    @DisplayName("partial then final cash payment: PARTIALLY_PAID, then PAID with one release event")
    void partialThenPaidFiresEventOnce() throws Exception {
        addCash(admin, "80.00", LocalDate.now().toString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(80.00))
                .andExpect(jsonPath("$.voided").value(false));
        assertThat(reload().getStatus()).isEqualTo(ProformaStatus.PARTIALLY_PAID);
        assertThat(reload().getPaidGross()).isEqualByComparingTo("80.00");
        assertThat(paidEvents()).isEmpty();

        addCash(admin, "120.00", LocalDate.now().toString()).andExpect(status().isOk());

        ClientProformaEntity paid = reload();
        assertThat(paid.getStatus()).isEqualTo(ProformaStatus.PAID);
        assertThat(paid.getReleasedAt()).isNotNull();
        assertThat(paidEvents()).hasSize(1);

        // a paid (released) proforma accepts nothing more; the event is not repeated
        addCash(admin, "1.00", LocalDate.now().toString())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("error.proforma.cash.notIssued"));
        assertThat(paidEvents()).hasSize(1);
    }

    @Test
    @DisplayName("void drops the amount from the paid sum and returns the status to ISSUED")
    void voidReturnsToIssued() throws Exception {
        String body = addCash(admin, "50.00", LocalDate.now().toString()).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long cashId = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).get("id").asLong();
        assertThat(reload().getStatus()).isEqualTo(ProformaStatus.PARTIALLY_PAID);
        // FOR-11-07 bug-report R1 #1: the cash is a SYSTEM income in the cash ledger, linked to the proforma
        // (counted once: the paid sum is 50, not 100).
        assertThat(reload().getPaidGross()).isEqualByComparingTo("50.00");
        assertThat(ledgerEntries(cashId)).isEqualTo(1L);
        assertThat(ledgerLinks(cashId)).isEqualByComparingTo("50.00");

        voidCash(admin, cashId, "{\"reason\":\"entered twice\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.voided").value(true))
                .andExpect(jsonPath("$.voidReason").value("entered twice"));

        assertThat(reload().getStatus()).isEqualTo(ProformaStatus.ISSUED);
        assertThat(reload().getPaidGross()).isEqualByComparingTo("0.00");
        assertThat(ledgerEntries(cashId)).isZero();
        voidCash(admin, cashId, "{\"reason\":\"again\"}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("error.proforma.cash.alreadyVoided"));
        mockMvc.perform(get(URL + "/" + proforma.getPayment().getId()).with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.proforma.cashPayments", hasSize(1)));
    }

    @Test
    @DisplayName("validation errors: blank void reason 400, amount above remaining 409, future date 400")
    void errors() throws Exception {
        String body = addCash(admin, "10.00", LocalDate.now().toString()).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long cashId = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).get("id").asLong();

        voidCash(admin, cashId, "{\"reason\":\"  \"}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("error.proforma.cash.voidReason"));
        addCash(admin, "190.01", LocalDate.now().toString()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("error.proforma.cash.exceedsRemaining"));
        addCash(admin, "5.00", LocalDate.now().plusDays(1).toString()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("error.proforma.cash.paidOnFuture"));
        addCash(admin, "0.00", LocalDate.now().toString()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("error.proforma.cash.amountInvalid"));
        voidCash(admin, 999999L, "{\"reason\":\"x\"}").andExpect(status().isNotFound());
        assertThat(reload().getPaidGross()).isEqualByComparingTo("10.00");
    }

    @Test
    @DisplayName("MANAGER (member) and FINANCIER may record cash; BUYER, FOREMAN and CLIENT are refused")
    void roles() throws Exception {
        RequestPostProcessor manager = as(memberUser("MANAGER", project), "MANAGER");
        RequestPostProcessor financier = as(user("FINANCIER"), "FINANCIER");
        addCash(manager, "10.00", LocalDate.now().toString()).andExpect(status().isOk());
        addCash(financier, "10.00", LocalDate.now().toString()).andExpect(status().isOk());

        for (String role : List.of("BUYER", "FOREMAN", "CLIENT")) {
            UserEntity u = memberUser(role, project);
            addCash(as(u, role), "1.00", LocalDate.now().toString()).andExpect(status().isForbidden());
            voidCash(as(u, role), 1L, "{\"reason\":\"x\"}").andExpect(status().isForbidden());
        }
        assertThat(reload().getPaidGross()).isEqualByComparingTo("20.00");
    }

    @Test
    @DisplayName("a MANAGER who is not a member of the project gets 404")
    void nonMemberManagerIsNotFound() throws Exception {
        RequestPostProcessor outsider = as(user("MANAGER"), "MANAGER");

        addCash(outsider, "10.00", LocalDate.now().toString()).andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ helpers

    private List<ProformaPaidEvent> paidEvents() {
        return events.stream(ProformaPaidEvent.class).toList();
    }

    private ClientProformaEntity reload() {
        em.flush();
        em.clear();
        return em.find(ClientProformaEntity.class, proforma.getId());
    }

    /** SYSTEM PROFORMA_CASH ledger lines of a cash payment (income, linked to the proforma). */
    private long ledgerEntries(long cashId) {
        return em.createQuery("select count(t) from BankTransactionEntity t where t.systemSource = "
                        + "com.foremen.dao.model.SystemSource.PROFORMA_CASH and t.systemSourceId = :id "
                        + "and t.amount > 0", Long.class)
                .setParameter("id", cashId).getSingleResult();
    }

    private java.math.BigDecimal ledgerLinks(long cashId) {
        return em.createQuery("select coalesce(sum(l.amount), 0) from BankTransactionLinkEntity l "
                        + "where l.transaction.systemSourceId = :id and l.clientProforma.id = :proforma",
                        java.math.BigDecimal.class)
                .setParameter("id", cashId).setParameter("proforma", proforma.getId()).getSingleResult();
    }

    private ResultActions addCash(RequestPostProcessor caller, String amount, String paidOn) throws Exception {
        return mockMvc.perform(post(URL + "/" + proforma.getPayment().getId() + "/cash-payments").with(caller)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":" + amount + ",\"paidOn\":\"" + paidOn + "\"}"));
    }

    private ResultActions voidCash(RequestPostProcessor caller, long cashId, String body) throws Exception {
        return mockMvc.perform(post(URL + "/" + proforma.getPayment().getId() + "/cash-payments/" + cashId
                + "/void").with(caller).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ClientProformaEntity issued(String total) {
        ClientProformaEntity p = new ClientProformaEntity();
        p.setProject(project);
        p.setStatus(ProformaStatus.ISSUED);
        p.setNumber("PF/CASH/" + unique());
        p.setDueDate(LocalDate.now().plusDays(5));
        p.setTotalGross(new BigDecimal(total));
        p.setPaidGross(BigDecimal.ZERO);
        em.persist(p);
        em.flush();
        return p;
    }
}

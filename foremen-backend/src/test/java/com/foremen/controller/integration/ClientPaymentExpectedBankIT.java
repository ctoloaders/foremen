package com.foremen.controller.integration;

import static org.assertj.core.api.Assertions.assertThat;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.foremen.dao.BankAccountDao;
import com.foremen.dao.BankConnectionDao;
import com.foremen.dao.model.BankAccountEntity;
import com.foremen.dao.model.BankAccountType;
import com.foremen.dao.model.BankConnectionEntity;
import com.foremen.dao.model.BankConnectionStatus;
import com.foremen.dao.model.BankTransactionEntity;
import com.foremen.dao.model.BankTxnStatus;
import com.foremen.dao.model.ClientProformaEntity;
import com.foremen.dao.model.FeedProvider;
import com.foremen.dao.model.LedgerOrigin;
import com.foremen.dao.model.OperationEntity;
import com.foremen.dao.model.ProjectEntity;
import com.foremen.dao.model.ProjectStatus;
import com.foremen.dao.model.ResourceEntity;
import com.foremen.dao.model.SaltEdgeMode;
import com.foremen.service.bank.connector.NormalizedTransaction;
import com.foremen.service.bank.connector.TransactionPage;
import com.foremen.service.bank.connector.TxnStatus;
import com.foremen.service.bank.ingest.BankTransactionIngestService;
import com.foremen.service.procurement.proforma.ProformaStatus;

/**
 * FOR-11-07 bug-report Round 2 #5: a proforma marked paid before its bank line arrives. The mark writes an EXPECTED
 * ledger line linked to the proforma; the next bank import adopts it (no duplicate); a void removes it.
 *
 * <p>Repeatability: unique per-run data inside the rolled-back transaction of the base class.
 */
class ClientPaymentExpectedBankIT extends ProcurementIntegrationTestBase {

    private static final String URL = "/api/client-payments";

    @Autowired
    private BankAccountDao accountDao;
    @Autowired
    private BankConnectionDao connectionDao;
    @Autowired
    private BankTransactionIngestService ingest;

    private ProjectEntity project;
    private RequestPostProcessor admin;
    private ClientProformaEntity proforma;
    private BankAccountEntity account;

    @BeforeEach
    void seed() {
        ResourceEntity cp = resource("CLIENT_PAYMENTS");
        OperationEntity update = operation("UPDATE");
        grant("MANAGER", cp, update);
        em.flush();
        permissionCache.invalidate("MANAGER");
        project = project(ProjectStatus.ACTIVE);
        admin = as(user("ADMIN"), "ADMIN");
        proforma = issued("200.00");
        account = bankAccount();
        em.flush();
        em.clear();
    }

    @Test
    @DisplayName("mark paid: PAID at once through an EXPECTED line; the bank import adopts it without a duplicate")
    void expectedThenAdopted() throws Exception {
        String body = expected(admin, "200.00", LocalDate.now().toString()).andExpect(status().isOk())
                .andExpect(jsonPath("$.method").value("BANK_EXPECTED"))
                .andReturn().getResponse().getContentAsString();
        long paymentId = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).get("id").asLong();

        em.flush();
        em.clear();
        ClientProformaEntity paid = em.find(ClientProformaEntity.class, proforma.getId());
        assertThat(paid.getStatus()).isEqualTo(ProformaStatus.PAID);
        assertThat(paid.getPaidGross()).isEqualByComparingTo("200.00");
        List<BankTransactionEntity> lines = linesOf(account);
        assertThat(lines).hasSize(1);
        assertThat(lines.get(0).getStatus()).isEqualTo(BankTxnStatus.EXPECTED);
        assertThat(lines.get(0).getOrigin()).isEqualTo(LedgerOrigin.SYSTEM);

        // the bank import delivers the real line: same amount, a day later
        NormalizedTransaction row = new NormalizedTransaction("EXT-" + unique(), TxnStatus.POSTED,
                new BigDecimal("200.00"), "PLN", LocalDate.now().plusDays(1), LocalDate.now().plusDays(1),
                "Przelew PF", "Jan Klient", null, null, null, null, false);
        var result = ingest.ingest(account, new TransactionPage(List.of(row), List.of(), null, true, 0), null);

        em.flush();
        em.clear();
        assertThat(result.inserted()).isZero();
        List<BankTransactionEntity> after = linesOf(account);
        assertThat(after).hasSize(1);
        BankTransactionEntity line = after.get(0);
        assertThat(line.getStatus()).isEqualTo(BankTxnStatus.POSTED);
        assertThat(line.getOrigin()).isEqualTo(LedgerOrigin.BANK_FEED);
        assertThat(line.getExternalId()).isEqualTo(row.externalId());
        assertThat(line.getSystemSource()).isNull();
        assertThat(em.find(ClientProformaEntity.class, proforma.getId()).getPaidGross())
                .isEqualByComparingTo("200.00");
        assertThat(em.createQuery("select count(c) from ClientProformaCashPaymentEntity c where c.id = :id",
                Long.class).setParameter("id", paymentId).getSingleResult()).isZero();
    }

    @Test
    @DisplayName("a bank line with another amount is inserted as usual and the expected line stays")
    void otherAmountIsNotAdopted() throws Exception {
        expected(admin, "200.00", LocalDate.now().toString()).andExpect(status().isOk());
        em.flush();
        em.clear();

        NormalizedTransaction row = new NormalizedTransaction("EXT-" + unique(), TxnStatus.POSTED,
                new BigDecimal("199.00"), "PLN", LocalDate.now(), LocalDate.now(), "x", "y", null, null, null, null,
                false);
        var result = ingest.ingest(account, new TransactionPage(List.of(row), List.of(), null, true, 0), null);

        assertThat(result.inserted()).isEqualTo(1);
        em.flush();
        em.clear();
        assertThat(linesOf(account)).hasSize(2);
    }

    @Test
    @DisplayName("void removes the expected line and returns the proforma to ISSUED")
    void voidRemovesLine() throws Exception {
        String body = expected(admin, "50.00", LocalDate.now().toString()).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long paymentId = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).get("id").asLong();

        mockMvc.perform(post(URL + "/" + proforma.getPayment().getId() + "/cash-payments/" + paymentId + "/void")
                        .with(admin).contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"mistake\"}"))
                .andExpect(status().isOk());

        em.flush();
        em.clear();
        assertThat(linesOf(account)).isEmpty();
        ClientProformaEntity reloaded = em.find(ClientProformaEntity.class, proforma.getId());
        assertThat(reloaded.getStatus()).isEqualTo(ProformaStatus.ISSUED);
        assertThat(reloaded.getPaidGross()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("no account and no matching payee IBAN is a 400")
    void accountRequired() throws Exception {
        mockMvc.perform(post(URL + "/" + proforma.getPayment().getId() + "/expected-bank-payments").with(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":10.00,\"paidOn\":\"" + LocalDate.now() + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("error.bank.expected.accountRequired"));
    }

    // ------------------------------------------------------------------ helpers

    private List<BankTransactionEntity> linesOf(BankAccountEntity a) {
        return em.createQuery("select t from BankTransactionEntity t where t.account.id = :id order by t.id",
                BankTransactionEntity.class).setParameter("id", a.getId()).getResultList();
    }

    private ResultActions expected(RequestPostProcessor caller, String amount, String paidOn) throws Exception {
        return mockMvc.perform(post(URL + "/" + proforma.getPayment().getId() + "/expected-bank-payments")
                .with(caller).contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\":" + amount + ",\"paidOn\":\"" + paidOn + "\",\"bankAccountId\":"
                        + account.getId() + "}"));
    }

    private BankAccountEntity bankAccount() {
        BankConnectionEntity c = new BankConnectionEntity();
        c.setProvider(FeedProvider.STUB);
        c.setProviderMode(SaltEdgeMode.CLIENT);
        c.setBankName("Stub Bank");
        c.setExternalConnectionId("EXP-CONN-" + unique());
        c.setStatus(BankConnectionStatus.ACTIVE);
        BankAccountEntity a = new BankAccountEntity();
        a.setType(BankAccountType.BANK);
        a.setName("Expected IT " + unique());
        a.setConnection(connectionDao.save(c));
        a.setExternalId("EXP-ACC-" + unique());
        a.setCurrency("PLN");
        return accountDao.save(a);
    }

    private ClientProformaEntity issued(String total) {
        ClientProformaEntity p = new ClientProformaEntity();
        p.setProject(project);
        p.setStatus(ProformaStatus.ISSUED);
        p.setNumber("PF/EXP/" + unique());
        p.setDueDate(LocalDate.now().plusDays(5));
        p.setTotalGross(new BigDecimal(total));
        p.setPaidGross(BigDecimal.ZERO);
        em.persist(p);
        em.flush();
        return p;
    }
}

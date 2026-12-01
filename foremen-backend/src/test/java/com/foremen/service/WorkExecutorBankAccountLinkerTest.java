package com.foremen.service;

import com.foremen.dao.BankAccountDao;
import com.foremen.dao.WorkExecutorDao;
import com.foremen.dao.model.BankAccountEntity;
import com.foremen.dao.model.WorkExecutorBankAccountEntity;
import com.foremen.dao.model.WorkExecutorEntity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** FOR-05-14 R1.9, R1.10: normalization and first-match linking of executor accounts. */
class WorkExecutorBankAccountLinkerTest {

    private final BankAccountDao bankAccountDao = mock(BankAccountDao.class);
    private final WorkExecutorBankAccountLinker linker =
            new WorkExecutorBankAccountLinker(bankAccountDao, mock(WorkExecutorDao.class));

    private static BankAccountEntity integration(long id, String iban, String accountNumber) {
        BankAccountEntity a = new BankAccountEntity();
        a.setId(id);
        a.setIban(iban);
        a.setAccountNumber(accountNumber);
        return a;
    }

    private static WorkExecutorEntity executor(String... numbers) {
        WorkExecutorEntity e = new WorkExecutorEntity();
        for (String n : numbers) {
            WorkExecutorBankAccountEntity acc = new WorkExecutorBankAccountEntity();
            acc.setAccountNumber(n);
            e.getBankAccounts().add(acc);
        }
        return e;
    }

    @Test
    void normalizeRemovesWhitespaceAndCountryPrefix() {
        assertEquals("61109010140000071219812874", WorkExecutorBankAccountLinker.normalize("PL 61 1090 1014 0000 0712 1981 2874"));
        assertEquals("61109010140000071219812874", WorkExecutorBankAccountLinker.normalize("61109010140000071219812874"));
        assertNull(WorkExecutorBankAccountLinker.normalize("  "));
        assertNull(WorkExecutorBankAccountLinker.normalize(null));
    }

    @Test
    void linksByIbanOrAccountNumberAndPicksFirstMatch() {
        when(bankAccountDao.findBankAccountsWithNumber()).thenReturn(List.of(
                integration(7L, "PL61109010140000071219812874", null),
                integration(9L, null, "61 1090 1014 0000 0712 1981 2874"),
                integration(11L, null, "12345678")));
        WorkExecutorEntity e = executor("61 1090 1014 0000 0712 1981 2874", "12345678", "999");

        linker.relink(e);

        assertEquals(7L, e.getBankAccounts().get(0).getBankAccountId());
        assertEquals(11L, e.getBankAccounts().get(1).getBankAccountId());
        assertNull(e.getBankAccounts().get(2).getBankAccountId());
    }

    @Test
    void clearsLinkWhenNoIntegrationAccountMatchesAnymore() {
        when(bankAccountDao.findBankAccountsWithNumber()).thenReturn(List.of());
        WorkExecutorEntity e = executor("12345678");
        e.getBankAccounts().get(0).setBankAccountId(5L);

        linker.relink(e);

        assertNull(e.getBankAccounts().get(0).getBankAccountId());
    }
}

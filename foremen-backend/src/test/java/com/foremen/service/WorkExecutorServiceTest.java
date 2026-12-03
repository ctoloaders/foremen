package com.foremen.service;

import com.foremen.dao.model.WorkExecutorEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.model.WorkExecutorBankAccountModel;
import com.foremen.service.model.WorkExecutorServiceExtendedModel;
import com.foremen.service.model.mapper.WorkExecutorServiceMapperImpl;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/** FOR-05-14 R1.3: NIP and bank account validation and normalization of the work executor directory. */
class WorkExecutorServiceTest {

    private static final String VALID_NIP = "5260250995";

    private final WorkExecutorServiceMapperImpl mapper = new WorkExecutorServiceMapperImpl();
    private final WorkExecutorService service = new WorkExecutorService(null, mapper, null, null, null, null, null);

    private static WorkExecutorServiceExtendedModel model(String nip, List<WorkExecutorBankAccountModel> accounts) {
        return new WorkExecutorServiceExtendedModel(null, "Firma Sp. z o.o.", "Firma", nip, "Warszawa", null, null, null, null,
                null, null, null, null, accounts);
    }

    private static WorkExecutorBankAccountModel account(String number, boolean isDefault) {
        return new WorkExecutorBankAccountModel(null, number, "Bank", "PLN", isDefault, null);
    }

    @Test
    void validModelPasses() {
        assertDoesNotThrow(() -> service.validateCreate(model(VALID_NIP, List.of(account("PL 61 1090 1014", true)))));
    }

    @Test
    void invalidNipChecksumIsRejected() {
        assertThrows(ForemenApiException.class, () -> service.validateCreate(model("5260250996", List.of())));
        assertThrows(ForemenApiException.class, () -> service.validateCreate(model("123", List.of())));
        assertThrows(ForemenApiException.class, () -> service.validateCreate(model(null, List.of())));
    }

    @Test
    void emptyAccountNumberIsRejected() {
        assertThrows(ForemenApiException.class,
                () -> service.validateCreate(model(VALID_NIP, List.of(account("  ", false)))));
    }

    @Test
    void twoDefaultAccountsAreRejected() {
        assertThrows(ForemenApiException.class, () -> service.validateUpdate(new WorkExecutorEntity(),
                model(VALID_NIP, List.of(account("111", true), account("222", true)))));
    }

    @Test
    void mapperStoresNormalizedNipAndAccountWithoutWhitespace() {
        WorkExecutorEntity entity = mapper.toCreateDaoModel(
                model("526-025-09-95", List.of(account("PL 61 1090 1014", true))));

        assertEquals(VALID_NIP, entity.getNip());
        assertEquals("PL6110901014", entity.getBankAccounts().get(0).getAccountNumber());
        // Bugfix round 2: names and the address keep their spaces.
        assertEquals("Firma Sp. z o.o.", entity.getLegalName());
    }
}

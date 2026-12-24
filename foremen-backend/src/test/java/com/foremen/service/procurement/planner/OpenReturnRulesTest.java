package com.foremen.service.procurement.planner;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.dao.model.ReceiptKind;
import com.foremen.service.procurement.planner.OpenReturnRules.Row;

/** FOR-11-05 bug-report Round 6 #10: the derived "open return / complaint" flag of a position. */
class OpenReturnRulesTest {

    private static final UUID BATCH = UUID.randomUUID();

    @Test
    @DisplayName("no receipts or only acceptances: no open return")
    void noReturn() {
        assertThat(OpenReturnRules.isOpen(List.of())).isFalse();
        assertThat(OpenReturnRules.isOpen(List.of(new Row(1, ReceiptKind.ACCEPTED, null)))).isFalse();
    }

    @Test
    @DisplayName("MISSING or RETURNED without a later acceptance is open")
    void returnWithoutLaterAcceptance() {
        assertThat(OpenReturnRules.isOpen(List.of(new Row(1, ReceiptKind.MISSING, null)))).isTrue();
        assertThat(OpenReturnRules.isOpen(List.of(new Row(1, ReceiptKind.ACCEPTED, null),
                new Row(2, ReceiptKind.RETURNED, null)))).isTrue();
    }

    @Test
    @DisplayName("an acceptance of the same batch does not close the return recorded with it")
    void sameBatchDoesNotClose() {
        assertThat(OpenReturnRules.isOpen(List.of(new Row(1, ReceiptKind.MISSING, BATCH),
                new Row(2, ReceiptKind.ACCEPTED, BATCH)))).isTrue();
    }

    @Test
    @DisplayName("a later acceptance of another batch closes the return")
    void laterAcceptanceCloses() {
        assertThat(OpenReturnRules.isOpen(List.of(new Row(1, ReceiptKind.MISSING, BATCH),
                new Row(2, ReceiptKind.ACCEPTED, UUID.randomUUID())))).isFalse();
        assertThat(OpenReturnRules.isOpen(List.of(new Row(1, ReceiptKind.RETURNED, null),
                new Row(2, ReceiptKind.ACCEPTED, null)))).isFalse();
    }

    @Test
    @DisplayName("an acceptance before the complaint does not close it")
    void earlierAcceptanceDoesNotClose() {
        assertThat(OpenReturnRules.isOpen(List.of(new Row(1, ReceiptKind.ACCEPTED, null),
                new Row(2, ReceiptKind.RETURNED, null), new Row(3, ReceiptKind.ACCEPTED, null),
                new Row(4, ReceiptKind.MISSING, null)))).isTrue();
    }
}

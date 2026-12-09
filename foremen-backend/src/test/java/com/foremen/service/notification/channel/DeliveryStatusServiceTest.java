package com.foremen.service.notification.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.dao.NotificationDeliveryLogDao;
import com.foremen.dao.model.NotificationDeliveryLogEntity;
import com.foremen.dao.model.ProviderDeliveryStatus;
import com.foremen.service.notification.channel.DeliveryStatusService.Result;

/**
 * FOR-05-07c task 9.7: provider status mapping and monotonic rules of {@link DeliveryStatusService}.
 *
 * <p><b>Validates: Requirements 20.7, 20.8, 20.10</b>
 */
class DeliveryStatusServiceTest {

    private static final OffsetDateTime T0 = OffsetDateTime.parse("2026-03-01T12:00:00Z");

    private NotificationDeliveryLogDao dao;
    private DeliveryStatusService service;
    private NotificationDeliveryLogEntity row;

    @BeforeEach
    void setUp() {
        dao = mock(NotificationDeliveryLogDao.class);
        row = new NotificationDeliveryLogEntity();
        when(dao.findFirstByProviderMessageId("ref")).thenReturn(Optional.of(row));
        when(dao.findFirstByProviderMessageId("missing")).thenReturn(Optional.empty());
        service = new DeliveryStatusService(dao);
    }

    @Test
    @DisplayName("SendGrid events map to statuses; open/click/processed carry no outcome")
    void sendGridMapping() {
        assertThat(DeliveryStatusService.fromSendGridEvent("delivered")).contains(ProviderDeliveryStatus.DELIVERED);
        assertThat(DeliveryStatusService.fromSendGridEvent("Deferred")).contains(ProviderDeliveryStatus.DEFERRED);
        assertThat(DeliveryStatusService.fromSendGridEvent("bounce")).contains(ProviderDeliveryStatus.BOUNCED);
        assertThat(DeliveryStatusService.fromSendGridEvent("dropped")).contains(ProviderDeliveryStatus.DROPPED);
        assertThat(DeliveryStatusService.fromSendGridEvent("spamreport")).contains(ProviderDeliveryStatus.SPAM_REPORT);
        assertThat(DeliveryStatusService.fromSendGridEvent("open")).isEmpty();
        assertThat(DeliveryStatusService.fromSendGridEvent("click")).isEmpty();
        assertThat(DeliveryStatusService.fromSendGridEvent("processed")).isEmpty();
        assertThat(DeliveryStatusService.fromSendGridEvent(null)).isEmpty();
    }

    @Test
    @DisplayName("Twilio statuses map; read counts as delivered; intermediate states carry no outcome")
    void twilioMapping() {
        assertThat(DeliveryStatusService.fromTwilioStatus("delivered")).contains(ProviderDeliveryStatus.DELIVERED);
        assertThat(DeliveryStatusService.fromTwilioStatus("read")).contains(ProviderDeliveryStatus.DELIVERED);
        assertThat(DeliveryStatusService.fromTwilioStatus("undelivered")).contains(ProviderDeliveryStatus.UNDELIVERED);
        assertThat(DeliveryStatusService.fromTwilioStatus("failed")).contains(ProviderDeliveryStatus.FAILED);
        for (String s : new String[] {"queued", "sending", "sent", "accepted", "scheduled", "", null}) {
            assertThat(DeliveryStatusService.fromTwilioStatus(s)).isEmpty();
        }
    }

    @Test
    @DisplayName("first event is stored with time and error")
    void firstEventApplied() {
        Result r = service.apply("ref", ProviderDeliveryStatus.BOUNCED, T0, "550 mailbox full");
        assertThat(r).isEqualTo(Result.APPLIED);
        assertThat(row.getDeliveryStatus()).isEqualTo(ProviderDeliveryStatus.BOUNCED);
        assertThat(row.getDeliveryStatusAt()).isEqualTo(T0);
        assertThat(row.getDeliveryError()).isEqualTo("550 mailbox full");
        verify(dao).save(row);
    }

    @Test
    @DisplayName("long error is truncated to 1000 characters and bot tokens are stripped")
    void errorSanitized() {
        service.apply("ref", ProviderDeliveryStatus.FAILED, T0, "x".repeat(3000));
        assertThat(row.getDeliveryError()).hasSize(1000);
        service.apply("ref", ProviderDeliveryStatus.FAILED, T0.plusSeconds(1), "see /bot123456:ABC-def_ghi/send");
        assertThat(row.getDeliveryError()).doesNotContain("ABC-def_ghi");
    }

    @Test
    @DisplayName("a final status is never replaced by DEFERRED, even a newer one")
    void finalNotReplacedByDeferred() {
        service.apply("ref", ProviderDeliveryStatus.DELIVERED, T0, null);
        Result r = service.apply("ref", ProviderDeliveryStatus.DEFERRED, T0.plusMinutes(5), "later");
        assertThat(r).isEqualTo(Result.IGNORED);
        assertThat(row.getDeliveryStatus()).isEqualTo(ProviderDeliveryStatus.DELIVERED);
        assertThat(row.getDeliveryStatusAt()).isEqualTo(T0);
    }

    @Test
    @DisplayName("a final replaces DEFERRED, also when its timestamp is older")
    void finalReplacesDeferred() {
        service.apply("ref", ProviderDeliveryStatus.DEFERRED, T0, "temporary");
        Result r = service.apply("ref", ProviderDeliveryStatus.DELIVERED, T0.minusSeconds(30), null);
        assertThat(r).isEqualTo(Result.APPLIED);
        assertThat(row.getDeliveryStatus()).isEqualTo(ProviderDeliveryStatus.DELIVERED);
        assertThat(row.getDeliveryError()).isNull();
    }

    @Test
    @DisplayName("DELIVERED stores no error, even when the provider sends a response text; it clears an earlier error")
    void deliveredStoresNoError() {
        service.apply("ref", ProviderDeliveryStatus.DEFERRED, T0, "temporary");
        assertThat(row.getDeliveryError()).isEqualTo("temporary");

        Result r = service.apply("ref", ProviderDeliveryStatus.DELIVERED, T0.plusSeconds(5), "250 2.0.0 OK");
        assertThat(r).isEqualTo(Result.APPLIED);
        assertThat(row.getDeliveryStatus()).isEqualTo(ProviderDeliveryStatus.DELIVERED);
        assertThat(row.getDeliveryError()).isNull();
    }

    @Test
    @DisplayName("an older final event is ignored, a newer one wins")
    void olderFinalIgnored() {
        service.apply("ref", ProviderDeliveryStatus.DELIVERED, T0, null);
        assertThat(service.apply("ref", ProviderDeliveryStatus.BOUNCED, T0.minusSeconds(1), "late"))
                .isEqualTo(Result.IGNORED);
        assertThat(row.getDeliveryStatus()).isEqualTo(ProviderDeliveryStatus.DELIVERED);
        assertThat(service.apply("ref", ProviderDeliveryStatus.BOUNCED, T0.plusSeconds(1), "later"))
                .isEqualTo(Result.APPLIED);
        assertThat(row.getDeliveryStatus()).isEqualTo(ProviderDeliveryStatus.BOUNCED);
    }

    @Test
    @DisplayName("an older DEFERRED does not replace a newer DEFERRED")
    void olderDeferredIgnored() {
        service.apply("ref", ProviderDeliveryStatus.DEFERRED, T0, "a");
        assertThat(service.apply("ref", ProviderDeliveryStatus.DEFERRED, T0.minusSeconds(10), "b"))
                .isEqualTo(Result.IGNORED);
        assertThat(row.getDeliveryError()).isEqualTo("a");
    }

    @Test
    @DisplayName("repeating the same event is a no-op")
    void idempotent() {
        assertThat(service.apply("ref", ProviderDeliveryStatus.DELIVERED, T0, null)).isEqualTo(Result.APPLIED);
        assertThat(service.apply("ref", ProviderDeliveryStatus.DELIVERED, T0, null)).isEqualTo(Result.IGNORED);
        verify(dao, times(1)).save(any());
    }

    @Test
    @DisplayName("unknown and blank references are reported and nothing is saved")
    void unknownReference() {
        assertThat(service.apply("missing", ProviderDeliveryStatus.DELIVERED, T0, null)).isEqualTo(Result.UNKNOWN_REFERENCE);
        assertThat(service.apply(" ", ProviderDeliveryStatus.DELIVERED, T0, null)).isEqualTo(Result.UNKNOWN_REFERENCE);
        assertThat(service.apply(null, ProviderDeliveryStatus.DELIVERED, T0, null)).isEqualTo(Result.UNKNOWN_REFERENCE);
        verify(dao, never()).save(any());
    }

    @Test
    @DisplayName("a repository failure is swallowed and reported as ERROR")
    void neverThrows() {
        when(dao.findFirstByProviderMessageId(anyString())).thenThrow(new IllegalStateException("db down"));
        assertThat(service.apply("ref", ProviderDeliveryStatus.DELIVERED, T0, null)).isEqualTo(Result.ERROR);
    }
}

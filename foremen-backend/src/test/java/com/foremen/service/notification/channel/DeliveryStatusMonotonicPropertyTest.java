package com.foremen.service.notification.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import com.foremen.dao.NotificationDeliveryLogDao;
import com.foremen.dao.model.NotificationDeliveryLogEntity;
import com.foremen.dao.model.ProviderDeliveryStatus;
import com.foremen.service.notification.channel.DeliveryStatusService.Result;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tag;

/**
 * FOR-05-07c task 9.7: monotonic rules of {@link DeliveryStatusService#apply} over arbitrary event sequences.
 * <ul>
 *   <li>Once a final status is stored the stored status stays final (never replaced by DEFERRED).</li>
 *   <li>While the stored status is final its timestamp never decreases (an older final is ignored).</li>
 *   <li>Applying the same event twice in a row changes nothing the second time (idempotent).</li>
 * </ul>
 *
 * <p><b>Validates: Requirements 20.8, 20.10</b>
 */
@Tag("Feature: FOR-05-07c-notification-channels, delivery status monotonic rules")
class DeliveryStatusMonotonicPropertyTest {

    private static final OffsetDateTime BASE = OffsetDateTime.parse("2026-03-01T12:00:00Z");

    record Event(ProviderDeliveryStatus status, long offsetSeconds, String error) { }

    @Provide
    Arbitrary<List<Event>> events() {
        Arbitrary<Event> event = Combinators.combine(
                Arbitraries.of(ProviderDeliveryStatus.values()),
                Arbitraries.longs().between(0, 50),
                Arbitraries.of("none", "err-a", "err-b").map(s -> "none".equals(s) ? null : s)).as(Event::new);
        return event.list().ofMinSize(1).ofMaxSize(25);
    }

    private static DeliveryStatusService serviceFor(NotificationDeliveryLogEntity row) {
        NotificationDeliveryLogDao dao = mock(NotificationDeliveryLogDao.class);
        when(dao.findFirstByProviderMessageId("ref")).thenReturn(Optional.of(row));
        return new DeliveryStatusService(dao);
    }

    @Property
    void finalIsNeverDowngradedOrMovedBackInTime(@ForAll("events") List<Event> events) {
        NotificationDeliveryLogEntity row = new NotificationDeliveryLogEntity();
        DeliveryStatusService service = serviceFor(row);
        boolean seenFinal = false;
        OffsetDateTime lastFinalAt = null;
        for (Event e : events) {
            service.apply("ref", e.status(), BASE.plusSeconds(e.offsetSeconds()), e.error());
            if (seenFinal) {
                assertThat(row.getDeliveryStatus().isFinal()).isTrue();
                assertThat(row.getDeliveryStatusAt()).isAfterOrEqualTo(lastFinalAt);
            }
            if (row.getDeliveryStatus() != null && row.getDeliveryStatus().isFinal()) {
                seenFinal = true;
                lastFinalAt = row.getDeliveryStatusAt();
            }
        }
    }

    @Property
    void repeatingTheLastEventIsIdempotent(@ForAll("events") List<Event> events) {
        NotificationDeliveryLogEntity row = new NotificationDeliveryLogEntity();
        DeliveryStatusService service = serviceFor(row);
        for (Event e : events) {
            OffsetDateTime at = BASE.plusSeconds(e.offsetSeconds());
            service.apply("ref", e.status(), at, e.error());
            ProviderDeliveryStatus status = row.getDeliveryStatus();
            OffsetDateTime statusAt = row.getDeliveryStatusAt();
            String error = row.getDeliveryError();

            Result again = service.apply("ref", e.status(), at, e.error());

            assertThat(again).isEqualTo(Result.IGNORED);
            assertThat(row.getDeliveryStatus()).isEqualTo(status);
            assertThat(row.getDeliveryStatusAt()).isEqualTo(statusAt);
            assertThat(row.getDeliveryError()).isEqualTo(error);
        }
    }

    @Example
    void deferredAfterDeliveredStaysDelivered() {
        NotificationDeliveryLogEntity row = new NotificationDeliveryLogEntity();
        DeliveryStatusService service = serviceFor(row);
        service.apply("ref", ProviderDeliveryStatus.DELIVERED, BASE, null);
        service.apply("ref", ProviderDeliveryStatus.DEFERRED, BASE.plusSeconds(60), "x");
        assertThat(row.getDeliveryStatus()).isEqualTo(ProviderDeliveryStatus.DELIVERED);
    }
}

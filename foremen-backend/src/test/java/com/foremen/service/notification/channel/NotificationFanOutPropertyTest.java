package com.foremen.service.notification.channel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.springframework.transaction.PlatformTransactionManager;

import com.foremen.dao.NotificationDao;
import com.foremen.dao.UserNotificationChannelDao;
import com.foremen.dao.model.DeliveryStatus;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.NotificationEntity;
import com.foremen.dao.model.RoleEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.UserNotificationChannelEntity;
import com.foremen.service.messagetemplate.MessageTemplateService;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Label;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.Tag;

/**
 * FOR-05-07c task 6.1: properties of {@link NotificationFanOutService} (design "Testing strategy").
 * <ul>
 *   <li>P1 Isolation: whatever subset of senders fails (result, throw, null result), every available
 *       sender is attempted exactly once and {@code deliver} never throws.</li>
 *   <li>P2 Availability: a sender is invoked iff the design's availability predicate holds; SMS is never
 *       invoked for roles other than CLIENT / MANAGER.</li>
 *   <li>P3 Log completeness: one log row per invoked sender, status matching the outcome, none for skipped
 *       channels, and a failing log writer does not stop the loop.</li>
 * </ul>
 * The availability oracle below is written independently of the production code, from the design.
 *
 * <p><b>Validates: Requirements 7.4, 7.5, 7.6, 7.10, 10.1</b>
 */
@Tag("Feature: FOR-05-07c-notification-channels, Property 1-3: fan-out isolation, availability, log completeness")
class NotificationFanOutPropertyTest {

    private static final long NOTIFICATION_ID = 77L;
    private static final long USER_ID = 5L;
    private static final List<String> ROLES = List.of("ADMIN", "MANAGER", "CLIENT", "FOREMAN", "WORKER", "FINANCIER");

    enum Outcome { OK, FAILED_RESULT, THROWS, NULL_RESULT }

    /** One generated channel configuration. rowMode: 0 = no row, 1 = row enabled, 2 = row disabled. */
    record ChannelSpec(boolean configured, int rowMode, boolean hasAddress, Outcome outcome) { }

    record Scenario(String role, boolean emailPresent, boolean phoneValid, Map<NotificationChannel, ChannelSpec> specs,
                    boolean logWriterFails) { }

    @Provide
    Arbitrary<Scenario> scenarios() {
        Arbitrary<ChannelSpec> spec = Combinators.combine(
                Arbitraries.of(true, false),
                Arbitraries.integers().between(0, 2),
                Arbitraries.of(true, false),
                Arbitraries.of(Outcome.values())).as(ChannelSpec::new);
        return Combinators.combine(
                Arbitraries.of(ROLES.toArray(new String[0])),
                Arbitraries.of(true, false),
                Arbitraries.of(true, false),
                spec, spec, spec, spec,
                Arbitraries.of(true, false)).as((role, email, phone, e, t, w, s, logFails) -> {
                    Map<NotificationChannel, ChannelSpec> m = new EnumMap<>(NotificationChannel.class);
                    m.put(NotificationChannel.EMAIL, e);
                    m.put(NotificationChannel.TELEGRAM, t);
                    m.put(NotificationChannel.WHATSAPP, w);
                    m.put(NotificationChannel.SMS, s);
                    return new Scenario(role, email, phone, m, logFails);
                });
    }

    // ------------------------------------------------------------------ test doubles

    static class StubSender implements NotificationChannelSender {
        final NotificationChannel channel;
        final boolean configured;
        final Outcome outcome;
        int calls;

        StubSender(NotificationChannel channel, boolean configured, Outcome outcome) {
            this.channel = channel;
            this.configured = configured;
            this.outcome = outcome;
        }

        @Override
        public NotificationChannel channel() {
            return channel;
        }

        @Override
        public boolean isConfigured() {
            return configured;
        }

        @Override
        public SendResult send(UserEntity recipient, ChannelAddress address, RenderedMessage message) {
            calls++;
            return switch (outcome) {
                case OK -> SendResult.ok();
                case FAILED_RESULT -> SendResult.failed("provider said no");
                case THROWS -> throw new IllegalStateException("boom " + channel);
                case NULL_RESULT -> null;
            };
        }
    }

    record LogRow(NotificationChannel channel, DeliveryStatus status, String body, String error) { }

    static class RecordingWriter extends DeliveryLogWriter {
        final List<LogRow> rows = new ArrayList<>();
        final boolean fail;

        RecordingWriter(boolean fail) {
            super(null, null);
            this.fail = fail;
        }

        @Override
        public void write(Long notificationId, Long userId, NotificationChannel channel, DeliveryStatus status,
                          String body, String errorMessage, String providerMessageId) {
            rows.add(new LogRow(channel, status, body, errorMessage));
            if (fail) {
                throw new IllegalStateException("log insert failed");
            }
        }
    }

    private record Harness(NotificationFanOutService service, Map<NotificationChannel, StubSender> senders,
                           RecordingWriter writer) { }

    private Harness harness(Scenario sc) {
        RoleEntity role = new RoleEntity();
        role.setCode(sc.role());
        UserEntity user = new UserEntity();
        user.setId(USER_ID);
        user.setRole(role);
        user.setLocale(Locale.forLanguageTag("pl"));
        user.setEmail(sc.emailPresent() ? "user@example.com" : "  ");
        user.setPhone(sc.phoneValid() ? "+48123456789" : "12ab");

        NotificationEntity n = new NotificationEntity();
        n.setId(NOTIFICATION_ID);
        n.setRecipient(user);
        n.setType("notification.test.type");
        n.setTitle("Title");
        n.setBody("Body");
        n.setDeepLink("/x");

        NotificationDao notificationDao = mock(NotificationDao.class);
        when(notificationDao.findById(NOTIFICATION_ID)).thenReturn(Optional.of(n));

        List<UserNotificationChannelEntity> rows = new ArrayList<>();
        Map<NotificationChannel, StubSender> senders = new EnumMap<>(NotificationChannel.class);
        for (NotificationChannel ch : NotificationChannel.values()) {
            ChannelSpec spec = sc.specs().get(ch);
            senders.put(ch, new StubSender(ch, spec.configured(), spec.outcome()));
            if (spec.rowMode() != 0) {
                UserNotificationChannelEntity row = new UserNotificationChannelEntity();
                row.setUser(user);
                row.setChannel(ch);
                row.setEnabled(spec.rowMode() == 1);
                row.setAddress(spec.hasAddress() ? "addr-" + ch : null);
                rows.add(row);
            }
        }
        UserNotificationChannelDao channelDao = mock(UserNotificationChannelDao.class);
        when(channelDao.findByUserId(USER_ID)).thenReturn(rows);

        MessageTemplateService templates = mock(MessageTemplateService.class);
        when(templates.tryRender(any(), any(), any())).thenReturn(Optional.empty());
        ChannelMessageComposer composer = new ChannelMessageComposer(templates, mock(NotificationChannelsProperties.class));

        RecordingWriter writer = new RecordingWriter(sc.logWriterFails());
        // order of senders in the list is deliberately not the enum order
        List<NotificationChannelSender> list = List.of(senders.get(NotificationChannel.SMS),
                senders.get(NotificationChannel.EMAIL), senders.get(NotificationChannel.WHATSAPP),
                senders.get(NotificationChannel.TELEGRAM));
        NotificationFanOutService service = new NotificationFanOutService(notificationDao, channelDao,
                new ChannelPolicy(), composer, writer, list, mock(PlatformTransactionManager.class));
        return new Harness(service, senders, writer);
    }

    /** Independent oracle of the design's availability predicate. */
    private static boolean expectedAvailable(Scenario sc, NotificationChannel ch) {
        ChannelSpec spec = sc.specs().get(ch);
        if (!spec.configured()) {
            return false;
        }
        if (ch == NotificationChannel.SMS && !(sc.role().equals("CLIENT") || sc.role().equals("MANAGER"))) {
            return false;
        }
        boolean enabled = spec.rowMode() == 0 ? ch == NotificationChannel.EMAIL : spec.rowMode() == 1;
        if (!enabled) {
            return false;
        }
        return switch (ch) {
            case EMAIL -> sc.emailPresent();
            case SMS -> sc.phoneValid();
            case TELEGRAM, WHATSAPP -> spec.rowMode() != 0 && spec.hasAddress();
        };
    }

    // ------------------------------------------------------------------ P1

    @Property(tries = 300)
    @Label("P1 isolation: every available sender is attempted exactly once, whatever the others do; deliver never throws")
    void isolation(@ForAll("scenarios") Scenario sc) {
        Harness h = harness(sc);
        assertThatCode(() -> h.service().deliver(NOTIFICATION_ID)).doesNotThrowAnyException();
        for (NotificationChannel ch : NotificationChannel.values()) {
            if (expectedAvailable(sc, ch)) {
                assertThat(h.senders().get(ch).calls).as("calls of %s", ch).isEqualTo(1);
            }
        }
    }

    // ------------------------------------------------------------------ P2

    @Property(tries = 300)
    @Label("P2 availability: a sender is invoked iff available; SMS never for roles other than CLIENT/MANAGER")
    void availability(@ForAll("scenarios") Scenario sc) {
        Harness h = harness(sc);
        h.service().deliver(NOTIFICATION_ID);
        for (NotificationChannel ch : NotificationChannel.values()) {
            assertThat(h.senders().get(ch).calls).as("calls of %s", ch)
                    .isEqualTo(expectedAvailable(sc, ch) ? 1 : 0);
        }
        if (!(sc.role().equals("CLIENT") || sc.role().equals("MANAGER"))) {
            assertThat(h.senders().get(NotificationChannel.SMS).calls).isZero();
        }
    }

    // ------------------------------------------------------------------ P3

    @Property(tries = 300)
    @Label("P3 log completeness: one row per invoked sender with the matching status; none for skipped channels")
    void logCompleteness(@ForAll("scenarios") Scenario sc) {
        Harness h = harness(sc);
        h.service().deliver(NOTIFICATION_ID);

        int invoked = h.senders().values().stream().mapToInt(s -> s.calls).sum();
        assertThat(h.writer().rows).hasSize(invoked);
        for (NotificationChannel ch : NotificationChannel.values()) {
            List<LogRow> forChannel = h.writer().rows.stream().filter(r -> r.channel() == ch).toList();
            if (!expectedAvailable(sc, ch)) {
                assertThat(forChannel).as("rows of skipped %s", ch).isEmpty();
                continue;
            }
            assertThat(forChannel).as("rows of %s", ch).hasSize(1);
            LogRow row = forChannel.get(0);
            boolean ok = sc.specs().get(ch).outcome() == Outcome.OK;
            assertThat(row.status()).isEqualTo(ok ? DeliveryStatus.SENT : DeliveryStatus.FAILED);
            assertThat(row.body()).contains("Title");
            if (ok) {
                assertThat(row.error()).isNull();
            } else {
                assertThat(row.error()).isNotBlank();
            }
        }
    }

    // ------------------------------------------------------------------ examples

    @Example
    @Label("an unknown notification id is a silent no-op (no sender, no log)")
    void unknownNotification() {
        Scenario sc = new Scenario("ADMIN", true, true, allSpecs(new ChannelSpec(true, 1, true, Outcome.OK)), false);
        Harness h = harness(sc);
        assertThatCode(() -> h.service().deliver(999L)).doesNotThrowAnyException();
        assertThat(h.senders().values()).allMatch(s -> s.calls == 0);
        assertThat(h.writer().rows).isEmpty();
    }

    @Example
    @Label("default preferences without any row: only EMAIL is attempted")
    void defaultsAttemptOnlyEmail() {
        Scenario sc = new Scenario("CLIENT", true, true, allSpecs(new ChannelSpec(true, 0, false, Outcome.OK)), false);
        Harness h = harness(sc);
        h.service().deliver(NOTIFICATION_ID);
        assertThat(h.writer().rows).extracting(LogRow::channel).containsExactly(NotificationChannel.EMAIL);
    }

    @Example
    @Label("a provider that throws and one that fails do not stop a later successful channel (R7.5, R7.6)")
    void failuresDoNotBlockOthers() {
        Map<NotificationChannel, ChannelSpec> specs = new EnumMap<>(NotificationChannel.class);
        specs.put(NotificationChannel.EMAIL, new ChannelSpec(true, 1, false, Outcome.THROWS));
        specs.put(NotificationChannel.TELEGRAM, new ChannelSpec(true, 1, true, Outcome.FAILED_RESULT));
        specs.put(NotificationChannel.WHATSAPP, new ChannelSpec(true, 1, true, Outcome.OK));
        specs.put(NotificationChannel.SMS, new ChannelSpec(true, 1, false, Outcome.OK));
        Harness h = harness(new Scenario("CLIENT", true, true, specs, false));
        h.service().deliver(NOTIFICATION_ID);
        assertThat(h.writer().rows).hasSize(4);
        assertThat(h.writer().rows).filteredOn(r -> r.status() == DeliveryStatus.SENT)
                .extracting(LogRow::channel)
                .containsExactlyInAnyOrder(NotificationChannel.WHATSAPP, NotificationChannel.SMS);
    }

    private static Map<NotificationChannel, ChannelSpec> allSpecs(ChannelSpec spec) {
        Map<NotificationChannel, ChannelSpec> m = new EnumMap<>(NotificationChannel.class);
        for (NotificationChannel ch : NotificationChannel.values()) {
            m.put(ch, spec);
        }
        return m;
    }

    // ------------------------------------------------------------------ listener (R7.4)

    @Example
    @Label("listener swallows a rejected executor submission (queue full)")
    void listenerSwallowsRejection() {
        NotificationFanOutService fanOut = mock(NotificationFanOutService.class);
        NotificationFanOutListener listener = new NotificationFanOutListener(fanOut, r -> {
            throw new RejectedExecutionException("queue full");
        });
        assertThatCode(() -> listener.onNotificationCreated(new NotificationCreatedEvent(1L, 2L)))
                .doesNotThrowAnyException();
    }

    @Example
    @Label("listener hands the notification id to the executor and the task calls deliver")
    void listenerSubmitsDelivery() {
        NotificationFanOutService fanOut = mock(NotificationFanOutService.class);
        AtomicBoolean submitted = new AtomicBoolean();
        NotificationFanOutListener listener = new NotificationFanOutListener(fanOut, r -> {
            submitted.set(true);
            r.run();
        });
        listener.onNotificationCreated(new NotificationCreatedEvent(42L, 2L));
        assertThat(submitted).isTrue();
        org.mockito.Mockito.verify(fanOut).deliver(42L);
    }

    @Example
    @Label("DeliveryLogWriter swallows a persistence failure (R10.2)")
    void logWriterSwallowsFailure() {
        com.foremen.dao.NotificationDeliveryLogDao dao = mock(com.foremen.dao.NotificationDeliveryLogDao.class);
        jakarta.persistence.EntityManager em = mock(jakarta.persistence.EntityManager.class);
        when(em.getReference(any(Class.class), anyLong())).thenThrow(new IllegalStateException("db down"));
        DeliveryLogWriter writer = new DeliveryLogWriter(dao, em);
        assertThatCode(() -> writer.write(1L, 2L, NotificationChannel.EMAIL, DeliveryStatus.SENT, "b", null, null))
                .doesNotThrowAnyException();
    }

    @Example
    @Label("DeliveryLogWriter truncates the error message to 1000 characters and stores the body")
    void logWriterTruncatesError() {
        com.foremen.dao.NotificationDeliveryLogDao dao = mock(com.foremen.dao.NotificationDeliveryLogDao.class);
        jakarta.persistence.EntityManager em = mock(jakarta.persistence.EntityManager.class);
        when(em.getReference(any(Class.class), anyLong())).thenAnswer(inv -> {
            Class<?> c = inv.getArgument(0);
            return c == UserEntity.class ? new UserEntity() : new NotificationEntity();
        });
        DeliveryLogWriter writer = new DeliveryLogWriter(dao, em);
        writer.write(1L, 2L, NotificationChannel.SMS, DeliveryStatus.FAILED, "text", "x".repeat(1500), null);
        org.mockito.ArgumentCaptor<com.foremen.dao.model.NotificationDeliveryLogEntity> cap =
                org.mockito.ArgumentCaptor.forClass(com.foremen.dao.model.NotificationDeliveryLogEntity.class);
        org.mockito.Mockito.verify(dao).save(cap.capture());
        assertThat(cap.getValue().getErrorMessage()).hasSize(1000);
        assertThat(cap.getValue().getBody()).isEqualTo("text");
        assertThat(cap.getValue().getStatus()).isEqualTo(DeliveryStatus.FAILED);
    }
}

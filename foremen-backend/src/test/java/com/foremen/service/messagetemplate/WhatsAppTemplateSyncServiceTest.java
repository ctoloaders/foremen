package com.foremen.service.messagetemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.foremen.dao.MessageTemplateDao;
import com.foremen.dao.MessageTemplateWhatsAppDao;
import com.foremen.dao.model.MessageTemplateEntity;
import com.foremen.dao.model.MessageTemplateWhatsAppEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.messagetemplate.WhatsAppTemplateSyncService.ActiveVersion;
import com.foremen.service.messagetemplate.WhatsAppTemplateSyncService.SyncResult;
import com.foremen.service.messagetemplate.WhatsAppTemplateSyncService.WhatsAppText;
import com.foremen.service.notification.channel.NotificationChannelsProperties;
import com.foremen.service.notification.channel.WhatsAppTemplateStatus;

/**
 * FOR-05-07c task 6.4: WhatsApp text builder, hashing, {@code activeVersion} selection and the sync flow
 * against a {@link TwilioContentGateway} stub (create, approve, reject, outdated after edit, Twilio down,
 * not configured). The DAOs are in-memory fakes, so no database is needed.
 *
 * <p><b>Validates: Requirements 18.1, 18.2, 18.3, 18.4, 18.5, 18.6, 18.7</b>
 */
class WhatsAppTemplateSyncServiceTest {

    private static final String BASE_URL = "https://app.example.test";

    // ------------------------------------------------------------ test doubles

    /** Hand-written Twilio Content stub: records calls, per-SID status, switchable failures. */
    static final class StubGateway implements TwilioContentGateway {
        final List<String> created = new ArrayList<>();
        final List<String> submitted = new ArrayList<>();
        final Map<String, ApprovalState> states = new HashMap<>();
        final Map<String, Map<String, String>> samples = new HashMap<>();
        Predicate<String> failCreateFor = name -> false;
        boolean failSubmit;
        boolean failFetch;
        private final AtomicLong sids = new AtomicLong(1000);

        @Override
        public String createTextContent(String friendlyName, String language, String body,
                                        Map<String, String> sampleVariables) {
            if (failCreateFor.test(friendlyName)) {
                throw new IllegalStateException("Twilio is down");
            }
            created.add(friendlyName);
            String sid = "HX" + sids.incrementAndGet();
            samples.put(friendlyName, sampleVariables);
            return sid;
        }

        @Override
        public void submitWhatsAppApproval(String contentSid, String approvalName) {
            if (failSubmit) {
                throw new IllegalStateException("approval endpoint unavailable");
            }
            submitted.add(approvalName);
        }

        @Override
        public ApprovalState fetchWhatsAppApproval(String contentSid) {
            if (failFetch) {
                throw new IllegalStateException("Twilio is down");
            }
            return states.getOrDefault(contentSid, new ApprovalState("pending", null));
        }

        int calls() {
            return created.size() + submitted.size();
        }
    }

    private final List<MessageTemplateEntity> templates = new ArrayList<>();
    private final List<MessageTemplateWhatsAppEntity> versions = new ArrayList<>();
    private final AtomicLong ids = new AtomicLong();
    private StubGateway gateway;
    private WhatsAppTemplateSyncService service;

    private static NotificationChannelsProperties props(boolean configured) {
        NotificationChannelsProperties.Twilio twilio = new NotificationChannelsProperties.Twilio(
                configured ? "ACxxxxxxxx" : "", configured ? "token" : "", "", "", "+48123456789", "", "", "",
                new NotificationChannelsProperties.TemplateSync(false, java.time.Duration.ofMinutes(15)));
        return new NotificationChannelsProperties(BASE_URL, new NotificationChannelsProperties.Telegram("", "", "", ""),
                twilio, new NotificationChannelsProperties.Executor(2, 8, 500));
    }

    @BeforeEach
    void setUp() {
        gateway = new StubGateway();
        service = newService(true, Runnable::run);
    }

    private WhatsAppTemplateSyncService newService(boolean configured, Executor executor) {
        MessageTemplateDao templateDao = mock(MessageTemplateDao.class);
        when(templateDao.findAll()).thenAnswer(inv -> new ArrayList<>(templates));
        when(templateDao.findById(anyLong())).thenAnswer(inv ->
                templates.stream().filter(t -> t.getId().equals(inv.getArgument(0))).findFirst());
        when(templateDao.findByKey(anyString())).thenAnswer(inv ->
                templates.stream().filter(t -> t.getKey().equals(inv.getArgument(0))).findFirst());

        MessageTemplateWhatsAppDao versionDao = mock(MessageTemplateWhatsAppDao.class);
        when(versionDao.save(any())).thenAnswer(inv -> {
            MessageTemplateWhatsAppEntity row = inv.getArgument(0);
            if (row.getId() == null) {
                row.setId(ids.incrementAndGet());
            }
            if (!versions.contains(row)) {
                versions.add(row);
            }
            return row;
        });
        when(versionDao.findByStatus(any())).thenAnswer(inv ->
                versions.stream().filter(v -> v.getStatus() == inv.getArgument(0)).toList());
        when(versionDao.findByTemplateId(anyLong())).thenAnswer(inv ->
                versions.stream().filter(v -> v.getTemplate().getId().equals(inv.getArgument(0))).toList());
        when(versionDao.findByTemplateIdAndLocaleAndTextHash(anyLong(), anyString(), anyString())).thenAnswer(inv ->
                versions.stream().filter(v -> v.getTemplate().getId().equals(inv.getArgument(0))
                        && v.getLocale().equals(inv.getArgument(1))
                        && v.getTextHash().equals(inv.getArgument(2))).findFirst());
        when(versionDao.findFirstByTemplateIdAndLocaleOrderByVersionDesc(anyLong(), anyString())).thenAnswer(inv ->
                versions.stream().filter(v -> v.getTemplate().getId().equals(inv.getArgument(0))
                                && v.getLocale().equals(inv.getArgument(1)))
                        .max(java.util.Comparator.comparingInt(MessageTemplateWhatsAppEntity::getVersion)));

        return new WhatsAppTemplateSyncService(templateDao, versionDao, gateway, props(configured), executor);
    }

    private MessageTemplateEntity addTemplate(String key, String ru, String pl, boolean sync, String... allowed) {
        MessageTemplateEntity t = new MessageTemplateEntity();
        t.setId(ids.incrementAndGet());
        t.setKey(key);
        t.setTextRu(ru);
        t.setTextPl(pl);
        t.setAllowedParams(List.of(allowed));
        t.setWhatsappSync(sync);
        templates.add(t);
        return t;
    }

    private MessageTemplateEntity sample() {
        return addTemplate("notification.test.approved", "Смета {{project}} утверждена клиентом",
                "Wycena {{project}} została zatwierdzona przez klienta", true, "project");
    }

    private MessageTemplateWhatsAppEntity version(MessageTemplateEntity t, String locale, int version) {
        return versions.stream().filter(v -> v.getTemplate().equals(t) && v.getLocale().equals(locale)
                && v.getVersion() == version).findFirst().orElseThrow();
    }

    // ============================================================ text builder

    @Nested
    @DisplayName("WhatsApp text builder (R18.3)")
    class Builder {

        @Test
        @DisplayName("named placeholders become positional, tail variable and static closing line are added")
        void positionalVariablesAndTail() {
            WhatsAppText built = WhatsAppTemplateSyncService.buildWhatsAppText(
                    "Смета {{project}} утверждена клиентом {{client}} сегодня {{project}} вечером", "ru");

            assertThat(built.variableNames()).containsExactly("project", "client", "_tail");
            assertThat(built.text()).startsWith("Смета {{1}} утверждена клиентом {{2}} сегодня {{1}} вечером\n\n{{3}}\n\n")
                    .endsWith("Foremen");
            assertThat(built.text()).doesNotContain("{{project}}");
        }

        @Test
        @DisplayName("the PL closing line is used for pl")
        void polishClosing() {
            WhatsAppText built = WhatsAppTemplateSyncService.buildWhatsAppText("Nowa wycena {{p}} jest gotowa do podpisu", "pl");

            assertThat(built.text()).endsWith("To automatyczne powiadomienie z systemu Foremen");
        }

        @Test
        @DisplayName("a body starting or ending with a variable gets static text around it")
        void startAndEndWithVariable() {
            WhatsAppText start = WhatsAppTemplateSyncService.buildWhatsAppText("{{a}} ждёт вашего решения в системе", "ru");
            WhatsAppText end = WhatsAppTemplateSyncService.buildWhatsAppText("Новый документ для вас готов {{a}}", "ru");

            assertThat(start.text()).startsWith("Foremen: {{1}} ждёт");
            assertThat(end.text()).contains("готов {{1}}.\n\n{{2}}");
        }

        @Test
        @DisplayName("a text without placeholders has only the tail variable")
        void noPlaceholders() {
            WhatsAppText built = WhatsAppTemplateSyncService.buildWhatsAppText("Клиент заполнил свои данные", "ru");

            assertThat(built.variableNames()).containsExactly("_tail");
            assertThat(built.text()).contains("Клиент заполнил свои данные\n\n{{1}}\n\n");
        }

        @Test
        @DisplayName("adjacent variables, blank text, too many variables for the words, too long body are rejected")
        void rejectedTexts() {
            assertThatThrownBy(() -> WhatsAppTemplateSyncService.buildWhatsAppText("Итого {{a}} {{b}} всё", "ru"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("next to each other");
            assertThatThrownBy(() -> WhatsAppTemplateSyncService.buildWhatsAppText("  ", "ru"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> WhatsAppTemplateSyncService.buildWhatsAppText(null, "ru"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> WhatsAppTemplateSyncService.buildWhatsAppText(
                    "x {{a}} y {{b}} z {{c}} w {{d}} v {{e}} u {{f}} t {{g}} s {{h}} r {{i}}", "ru"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("non-variable words");
            assertThatThrownBy(() -> WhatsAppTemplateSyncService.buildWhatsAppText("слово ".repeat(200), "ru"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("1024");
        }

        @Test
        @DisplayName("sanitizeVariable collapses whitespace, caps the length and never returns blank")
        void sanitize() {
            assertThat(WhatsAppTemplateSyncService.sanitizeVariable("a\n\nb\t\tc    d")).isEqualTo("a b c d");
            assertThat(WhatsAppTemplateSyncService.sanitizeVariable("   ")).isEqualTo("-");
            assertThat(WhatsAppTemplateSyncService.sanitizeVariable(null)).isEqualTo("-");
            assertThat(WhatsAppTemplateSyncService.sanitizeVariable("x".repeat(5000)))
                    .hasSize(WhatsAppTemplateSyncService.MAX_VARIABLE_LENGTH);
        }

        @Test
        @DisplayName("sha256 is stable and hex; approval names use only [a-z0-9_]")
        void hashAndNames() {
            assertThat(WhatsAppTemplateSyncService.sha256("abc"))
                    .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
            assertThat(WhatsAppTemplateSyncService.approvalName("notification.offer.discount.request", "pl", 3))
                    .isEqualTo("foremen_notification_offer_discount_request_pl_v3");
        }
    }

    // ============================================================ sync flow

    @Nested
    @DisplayName("Sync flow against the Twilio Content stub")
    class SyncFlow {

        @Test
        @DisplayName("create: one Content template per locale is created and submitted, rows are PENDING (R18.2)")
        void createsAndSubmitsBothLocales() {
            MessageTemplateEntity t = sample();

            SyncResult result = service.syncAll();

            assertThat(result.available()).isTrue();
            assertThat(result.submitted()).isEqualTo(2);
            assertThat(result.failed()).isZero();
            assertThat(gateway.created).containsExactly(
                    "foremen_notification_test_approved_ru_v1", "foremen_notification_test_approved_pl_v1");
            assertThat(gateway.submitted).hasSize(2);
            MessageTemplateWhatsAppEntity ru = version(t, "ru", 1);
            assertThat(ru.getStatus()).isEqualTo(WhatsAppTemplateStatus.PENDING);
            assertThat(ru.getTwilioContentSid()).startsWith("HX");
            assertThat(ru.getVariableNames()).containsExactly("project", "_tail");
            assertThat(ru.getSubmittedAt()).isNotNull();
            assertThat(ru.getTextHash()).hasSize(64);
            // sample values: placeholder names for variables
            assertThat(gateway.samples.get("foremen_notification_test_approved_ru_v1")).containsEntry("1", "project")
                    .containsKey("2");
        }

        @Test
        @DisplayName("create: running the sync again creates nothing for an unchanged text (hash match)")
        void secondRunIsIdempotent() {
            sample();
            service.syncAll();
            int calls = gateway.calls();

            SyncResult again = service.syncAll();

            assertThat(again.submitted()).isZero();
            assertThat(gateway.calls()).isEqualTo(calls);
            assertThat(versions).hasSize(2);
        }

        @Test
        @DisplayName("whatsapp_sync=false is skipped by syncAll but syncOne is an explicit action")
        void whatsappSyncFlag() {
            MessageTemplateEntity off = addTemplate("notification.test.off", "Один два три {{a}} четыре пять",
                    "Raz dwa trzy {{a}} cztery pięć", false, "a");

            assertThat(service.syncAll().submitted()).isZero();
            assertThat(versions).isEmpty();

            assertThat(service.syncOne(off.getId()).submitted()).isEqualTo(2);
        }

        @Test
        @DisplayName("syncOne of an unknown id is 404 error.messageTemplate.notFound")
        void syncOneUnknown() {
            assertThatThrownBy(() -> service.syncOne(999L)).isInstanceOfSatisfying(ForemenApiException.class, ex -> {
                assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                assertThat(ex.getMessageCode()).isEqualTo("error.messageTemplate.notFound");
            });
        }

        @Test
        @DisplayName("approve: a refresh maps the Twilio status to APPROVED and the version becomes active (R18.4, R18.5)")
        void approvedVersionBecomesActive() {
            MessageTemplateEntity t = sample();
            service.syncAll();
            assertThat(service.activeVersion(t.getKey(), "ru")).as("pending is not active").isEmpty();

            gateway.states.put(version(t, "ru", 1).getTwilioContentSid(),
                    new TwilioContentGateway.ApprovalState("approved", null));
            SyncResult refreshed = service.refreshPending();

            assertThat(refreshed.refreshed()).isEqualTo(2);
            assertThat(version(t, "ru", 1).getStatus()).isEqualTo(WhatsAppTemplateStatus.APPROVED);
            assertThat(version(t, "ru", 1).getCheckedAt()).isNotNull();
            assertThat(version(t, "pl", 1).getStatus()).isEqualTo(WhatsAppTemplateStatus.PENDING);
            Optional<ActiveVersion> active = service.activeVersion(t.getKey(), "ru");
            assertThat(active).isPresent();
            assertThat(active.get().version()).isEqualTo(1);
            assertThat(active.get().variableNames()).containsExactly("project", "_tail");
            assertThat(service.activeVersion(t.getKey(), "pl")).isEmpty();
        }

        @Test
        @DisplayName("reject: REJECTED keeps the reason and is never active (R18.4)")
        void rejectedVersion() {
            MessageTemplateEntity t = sample();
            service.syncAll();
            gateway.states.put(version(t, "pl", 1).getTwilioContentSid(),
                    new TwilioContentGateway.ApprovalState("rejected", "INVALID_FORMAT"));
            gateway.states.put(version(t, "ru", 1).getTwilioContentSid(),
                    new TwilioContentGateway.ApprovalState("rejected", " "));

            service.refreshPending();

            assertThat(version(t, "pl", 1).getStatus()).isEqualTo(WhatsAppTemplateStatus.REJECTED);
            assertThat(version(t, "pl", 1).getRejectionReason()).isEqualTo("INVALID_FORMAT");
            assertThat(version(t, "ru", 1).getRejectionReason()).as("blank reason falls back to the status")
                    .isEqualTo("rejected");
            assertThat(service.activeVersion(t.getKey(), "pl")).isEmpty();
            // rejected rows are not refreshed again
            assertThat(service.refreshPending().refreshed()).isZero();
        }

        @Test
        @DisplayName("outdated after edit: the old approved version is never used for the new text (R18.5)")
        void outdatedAfterEdit() {
            MessageTemplateEntity t = sample();
            service.syncAll();
            for (String locale : List.of("ru", "pl")) {
                gateway.states.put(version(t, locale, 1).getTwilioContentSid(),
                        new TwilioContentGateway.ApprovalState("approved", null));
            }
            service.refreshPending();
            assertThat(service.activeVersion(t.getKey(), "ru")).isPresent();

            t.setTextRu("Смета {{project}} изменена менеджером проекта");
            assertThat(service.activeVersion(t.getKey(), "ru")).as("old hash").isEmpty();
            assertThat(service.isOutdated(t, version(t, "ru", 1))).isTrue();
            assertThat(service.isOutdated(t, version(t, "pl", 1))).isFalse();
            assertThat(service.activeVersion(t.getKey(), "pl")).as("unchanged locale stays active").isPresent();

            SyncResult result = service.syncOne(t.getId());

            assertThat(result.submitted()).isEqualTo(1);
            MessageTemplateWhatsAppEntity v2 = version(t, "ru", 2);
            assertThat(v2.getStatus()).isEqualTo(WhatsAppTemplateStatus.PENDING);
            assertThat(version(t, "ru", 1).getStatus()).as("older versions are kept").isEqualTo(WhatsAppTemplateStatus.APPROVED);
            assertThat(service.activeVersion(t.getKey(), "ru")).as("v2 is not approved yet").isEmpty();

            gateway.states.put(v2.getTwilioContentSid(), new TwilioContentGateway.ApprovalState("approved", null));
            service.refreshPending();

            assertThat(service.activeVersion(t.getKey(), "ru")).hasValueSatisfying(a -> assertThat(a.version()).isEqualTo(2));
        }

        @Test
        @DisplayName("activeVersion: unknown key, null arguments and an unconvertible text give empty")
        void activeVersionEdgeCases() {
            MessageTemplateEntity t = sample();

            assertThat(service.activeVersion("nope", "ru")).isEmpty();
            assertThat(service.activeVersion(null, "ru")).isEmpty();
            assertThat(service.activeVersion(t.getKey(), null)).isEmpty();
            t.setTextRu("{{a}} {{b}}");
            assertThat(service.activeVersion(t.getKey(), "ru")).isEmpty();
        }

        @Test
        @DisplayName("an unconvertible text is recorded on its row and does not stop the other locale")
        void unconvertibleTextIsRecorded() {
            MessageTemplateEntity t = addTemplate("notification.test.bad", "Итого {{a}} {{b}} всё",
                    "Razem dwa trzy cztery {{a}} pięć sześć", true, "a", "b");

            SyncResult result = service.syncAll();

            assertThat(result.failed()).isEqualTo(1);
            assertThat(result.submitted()).isEqualTo(1);
            MessageTemplateWhatsAppEntity bad = version(t, "ru", 1);
            assertThat(bad.getStatus()).isEqualTo(WhatsAppTemplateStatus.UNKNOWN);
            assertThat(bad.getRejectionReason()).contains("next to each other");
            assertThat(bad.getTwilioContentSid()).isNull();
            assertThat(version(t, "pl", 1).getStatus()).isEqualTo(WhatsAppTemplateStatus.PENDING);
        }
    }

    // ============================================================ failures

    @Nested
    @DisplayName("Twilio down and not configured (R18.7)")
    class Failures {

        @Test
        @DisplayName("Twilio down on create: recorded on the row (UNKNOWN + message), other templates still sync")
        void twilioDownIsolatedPerTemplate() {
            MessageTemplateEntity broken = addTemplate("notification.test.broken", "Раз два три {{a}} четыре пять",
                    "Raz dwa trzy {{a}} cztery pięć", true, "a");
            MessageTemplateEntity fine = sample();
            gateway.failCreateFor = name -> name.contains("broken");

            SyncResult result = service.syncAll();

            assertThat(result.available()).isTrue();
            assertThat(result.failed()).isEqualTo(2);
            assertThat(result.submitted()).isEqualTo(2);
            MessageTemplateWhatsAppEntity row = version(broken, "ru", 1);
            assertThat(row.getStatus()).isEqualTo(WhatsAppTemplateStatus.UNKNOWN);
            assertThat(row.getRejectionReason()).contains("Twilio is down");
            assertThat(row.getTwilioContentSid()).isNull();
            assertThat(version(fine, "ru", 1).getStatus()).isEqualTo(WhatsAppTemplateStatus.PENDING);
        }

        @Test
        @DisplayName("after Twilio recovers the failed row is retried in place, same version number")
        void failedRowIsRetried() {
            MessageTemplateEntity t = sample();
            gateway.failCreateFor = name -> true;
            service.syncAll();
            assertThat(versions).hasSize(2);
            gateway.failCreateFor = name -> false;

            SyncResult result = service.syncAll();

            assertThat(result.submitted()).isEqualTo(2);
            assertThat(versions).hasSize(2);
            assertThat(version(t, "ru", 1).getStatus()).isEqualTo(WhatsAppTemplateStatus.PENDING);
            assertThat(version(t, "ru", 1).getRejectionReason()).isNull();
        }

        @Test
        @DisplayName("approval submit failure keeps the Content SID; the retry does not create a second Content")
        void submitFailureKeepsSid() {
            MessageTemplateEntity t = sample();
            gateway.failSubmit = true;

            SyncResult first = service.syncAll();

            assertThat(first.failed()).isEqualTo(2);
            assertThat(version(t, "ru", 1).getTwilioContentSid()).isNotNull();
            assertThat(version(t, "ru", 1).getStatus()).isEqualTo(WhatsAppTemplateStatus.UNKNOWN);
            assertThat(gateway.created).hasSize(2);

            gateway.failSubmit = false;
            service.syncAll();

            assertThat(gateway.created).as("no duplicate Content").hasSize(2);
            assertThat(version(t, "ru", 1).getStatus()).isEqualTo(WhatsAppTemplateStatus.PENDING);
        }

        @Test
        @DisplayName("Twilio down on refresh: the row stays PENDING with a note, nothing throws")
        void refreshFailure() {
            MessageTemplateEntity t = sample();
            service.syncAll();
            gateway.failFetch = true;

            SyncResult result = service.refreshPending();

            assertThat(result.failed()).isEqualTo(2);
            assertThat(version(t, "ru", 1).getStatus()).isEqualTo(WhatsAppTemplateStatus.PENDING);
            assertThat(version(t, "ru", 1).getRejectionReason()).startsWith("Status refresh failed");
        }

        @Test
        @DisplayName("not configured: every entry point returns available=false and Twilio is never called")
        void notConfigured() {
            service = newService(false, Runnable::run);
            MessageTemplateEntity t = sample();

            assertThat(service.isAvailable()).isFalse();
            assertThat(service.syncAll()).isEqualTo(new SyncResult(false, 0, 0, 0));
            assertThat(service.syncOne(t.getId()).available()).isFalse();
            assertThat(service.refreshPending().available()).isFalse();
            service.syncAfterUpdate(t.getId());

            assertThat(gateway.calls()).isZero();
            assertThat(versions).isEmpty();
        }
    }

    // ============================================================ after update

    @Nested
    @DisplayName("Sync after a text update (R18.6 c)")
    class AfterUpdate {

        @Test
        @DisplayName("the MessageTemplateUpdatedEvent triggers a background sync of that one template")
        void updateEventSyncsTemplate() {
            MessageTemplateEntity t = sample();
            MessageTemplateEntity other = addTemplate("notification.test.other", "Раз два три {{a}} четыре пять",
                    "Raz dwa trzy {{a}} cztery pięć", true, "a");

            service.onTemplateUpdated(new MessageTemplateUpdatedEvent(t.getId(), t.getKey(), true));

            assertThat(versions).extracting(v -> v.getTemplate().getId()).containsOnly(t.getId());
            assertThat(versions).hasSize(2);
            assertThat(other.getId()).isNotNull();
        }

        @Test
        @DisplayName("a template with whatsapp_sync=false is not synced after an update")
        void syncFlagOffIsSkipped() {
            MessageTemplateEntity t = addTemplate("notification.test.off", "Раз два три {{a}} четыре пять",
                    "Raz dwa trzy {{a}} cztery pięć", false, "a");

            service.syncAfterUpdate(t.getId());

            assertThat(versions).isEmpty();
        }

        @Test
        @DisplayName("a rejecting executor, a failing task and null arguments never throw")
        void neverThrows() {
            MessageTemplateEntity t = sample();
            WhatsAppTemplateSyncService rejecting = newService(true, task -> {
                throw new java.util.concurrent.RejectedExecutionException("queue full");
            });

            assertThatCode(() -> rejecting.syncAfterUpdate(t.getId())).doesNotThrowAnyException();
            assertThatCode(() -> service.syncAfterUpdate(null)).doesNotThrowAnyException();
            assertThatCode(() -> service.onTemplateUpdated(null)).doesNotThrowAnyException();
            assertThatCode(() -> service.syncAfterUpdate(12345L)).doesNotThrowAnyException();
            assertThat(versions).isEmpty();
        }
    }

    // ============================================================ variables

    @Nested
    @DisplayName("ContentVariables for sending (R18.3)")
    class ContentVariables {

        private final ActiveVersion active = new ActiveVersion("HX1", 1, List.of("project", "client", "_tail"));

        @Test
        @DisplayName("params fill the positional variables, body and link fill the tail on one line")
        void mapping() {
            Map<String, Object> params = new HashMap<>();
            params.put("project", "Dom\nna Wiśle");
            params.put("client", 42);

            Map<String, String> vars = service.buildContentVariables(active, params, "Szczegóły\n\nponiżej", BASE_URL + "/p/1");

            assertThat(vars).containsExactly(
                    Map.entry("1", "Dom na Wiśle"),
                    Map.entry("2", "42"),
                    Map.entry("3", "Szczegóły poniżej " + BASE_URL + "/p/1"));
        }

        @Test
        @DisplayName("a missing param becomes '-' and an empty tail falls back to the public base URL")
        void fallbacks() {
            Map<String, String> vars = service.buildContentVariables(active, null, "  ", null);

            assertThat(vars).containsEntry("1", "-").containsEntry("2", "-").containsEntry("3", BASE_URL);
        }

        @Test
        @DisplayName("link without body is the tail on its own")
        void linkOnly() {
            Map<String, String> vars = service.buildContentVariables(active, Map.of(), null, BASE_URL + "/x");

            assertThat(vars.get("3")).isEqualTo(BASE_URL + "/x");
        }
    }
}

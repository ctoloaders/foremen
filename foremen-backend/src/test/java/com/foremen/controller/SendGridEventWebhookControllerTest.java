package com.foremen.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.foremen.dao.NotificationDeliveryLogDao;
import com.foremen.dao.model.NotificationDeliveryLogEntity;
import com.foremen.dao.model.ProviderDeliveryStatus;
import com.foremen.service.notification.channel.DeliveryStatusService;
import com.foremen.service.notification.channel.SendGridEventSignatureVerifier;
import com.foremen.testsupport.WebhookTestSigning;

/**
 * FOR-05-07c task 9.7: SendGrid event webhook controller over a real signature verifier and a real
 * {@link DeliveryStatusService} backed by an in-memory log.
 *
 * <p><b>Validates: Requirements 20.5, 20.7, 20.11, 20.12</b>
 */
class SendGridEventWebhookControllerTest {

    private final KeyPair pair = WebhookTestSigning.generateEcKeyPair();
    private final Map<String, NotificationDeliveryLogEntity> rows = new HashMap<>();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        NotificationDeliveryLogDao dao = mock(NotificationDeliveryLogDao.class);
        when(dao.findFirstByProviderMessageId(anyString()))
                .thenAnswer(inv -> Optional.ofNullable(rows.get(inv.<String>getArgument(0))));
        mvc = build(WebhookTestSigning.publicKeyBase64(pair), dao);
    }

    private MockMvc build(String publicKey, NotificationDeliveryLogDao dao) {
        return MockMvcBuilders.standaloneSetup(new SendGridEventWebhookController(
                new SendGridEventSignatureVerifier(publicKey), new DeliveryStatusService(dao))).build();
    }

    private NotificationDeliveryLogEntity row(String ref) {
        NotificationDeliveryLogEntity r = new NotificationDeliveryLogEntity();
        rows.put(ref, r);
        return r;
    }

    private org.springframework.test.web.servlet.ResultActions send(MockMvc target, String body, String signature,
            String timestamp) throws Exception {
        var req = post("/api/public/sendgrid/events").contentType(MediaType.APPLICATION_JSON)
                .content(body.getBytes(StandardCharsets.UTF_8));
        if (signature != null) {
            req.header(SendGridEventWebhookController.SIGNATURE_HEADER, signature);
        }
        if (timestamp != null) {
            req.header(SendGridEventWebhookController.TIMESTAMP_HEADER, timestamp);
        }
        return target.perform(req);
    }

    private org.springframework.test.web.servlet.ResultActions signed(String body) throws Exception {
        String ts = String.valueOf(Instant.now().getEpochSecond());
        return send(mvc, body, WebhookTestSigning.sendGridSignature(pair.getPrivate(), ts,
                body.getBytes(StandardCharsets.UTF_8)), ts);
    }

    @Test
    @DisplayName("unknown refs answer 200 while known refs in the same batch are applied")
    void unknownRefDoesNotBlockKnownRefs() throws Exception {
        NotificationDeliveryLogEntity known = row("known-1");
        NotificationDeliveryLogEntity other = row("known-2");
        long t = Instant.now().getEpochSecond();
        String body = "[{\"event\":\"delivered\",\"foremen_ref\":\"known-1\",\"response\":\"250 2.0.0 OK\",\"timestamp\":" + t + "},"
                + "{\"event\":\"delivered\",\"foremen_ref\":\"ghost\",\"timestamp\":" + t + "},"
                + "{\"event\":\"open\",\"foremen_ref\":\"known-1\",\"timestamp\":" + t + "},"
                + "{\"event\":\"bounce\",\"foremen_ref\":\"known-2\",\"reason\":\"550 no such user\",\"timestamp\":" + t + "},"
                + "{\"event\":\"delivered\",\"timestamp\":" + t + "},"
                + "\"junk\"]";

        signed(body).andExpect(status().isOk());

        assertThat(known.getDeliveryStatus()).isEqualTo(ProviderDeliveryStatus.DELIVERED);
        assertThat(known.getDeliveryError()).isNull();
        assertThat(known.getDeliveryStatusAt().toEpochSecond()).isEqualTo(t);
        assertThat(other.getDeliveryStatus()).isEqualTo(ProviderDeliveryStatus.BOUNCED);
        assertThat(other.getDeliveryError()).isEqualTo("550 no such user");
    }

    @Test
    @DisplayName("an unparseable but correctly signed payload still answers 200")
    void unparseablePayload() throws Exception {
        signed("{not json").andExpect(status().isOk());
    }

    @Test
    @DisplayName("an invalid signature answers 403 and nothing is applied")
    void invalidSignature() throws Exception {
        NotificationDeliveryLogEntity known = row("known-1");
        String body = "[{\"event\":\"delivered\",\"foremen_ref\":\"known-1\"}]";
        String ts = String.valueOf(Instant.now().getEpochSecond());
        KeyPair other = WebhookTestSigning.generateEcKeyPair();
        send(mvc, body, WebhookTestSigning.sendGridSignature(other.getPrivate(), ts,
                body.getBytes(StandardCharsets.UTF_8)), ts).andExpect(status().isForbidden());
        send(mvc, body, null, ts).andExpect(status().isForbidden());
        send(mvc, body, "bm90LWEtc2ln", null).andExpect(status().isForbidden());
        assertThat(known.getDeliveryStatus()).isNull();
    }

    @Test
    @DisplayName("a correctly signed but stale request answers 403")
    void staleSignature() throws Exception {
        row("known-1");
        String body = "[{\"event\":\"delivered\",\"foremen_ref\":\"known-1\"}]";
        String ts = String.valueOf(Instant.now().getEpochSecond() - 3600);
        send(mvc, body, WebhookTestSigning.sendGridSignature(pair.getPrivate(), ts,
                body.getBytes(StandardCharsets.UTF_8)), ts).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("without a configured public key every request answers 403")
    void keyNotConfigured() throws Exception {
        MockMvc unconfigured = build("", mock(NotificationDeliveryLogDao.class));
        String body = "[{\"event\":\"delivered\",\"foremen_ref\":\"known-1\"}]";
        String ts = String.valueOf(Instant.now().getEpochSecond());
        send(unconfigured, body, WebhookTestSigning.sendGridSignature(pair.getPrivate(), ts,
                body.getBytes(StandardCharsets.UTF_8)), ts).andExpect(status().isForbidden());
    }
}

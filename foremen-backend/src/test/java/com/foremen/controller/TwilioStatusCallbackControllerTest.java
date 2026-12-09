package com.foremen.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.foremen.dao.NotificationDeliveryLogDao;
import com.foremen.dao.model.NotificationDeliveryLogEntity;
import com.foremen.dao.model.ProviderDeliveryStatus;
import com.foremen.service.notification.channel.DeliveryStatusService;
import com.foremen.service.notification.channel.NotificationChannelsProperties;
import com.foremen.testsupport.WebhookTestSigning;

/**
 * FOR-05-07c task 9.7: Twilio status callback; signatures are produced with the Twilio-compatible HMAC-SHA1
 * scheme (url + sorted parameter names and values) and verified by the real {@code RequestValidator}.
 *
 * <p><b>Validates: Requirements 20.6, 20.7, 20.11, 20.12</b>
 */
class TwilioStatusCallbackControllerTest {

    private static final String TOKEN = "unit-twilio-auth-token";
    private static final String URL = "https://api.example.test/api/public/twilio/status";

    private final NotificationDeliveryLogEntity row = new NotificationDeliveryLogEntity();

    private MockMvc build(String authToken, String callbackUrl) {
        NotificationDeliveryLogDao dao = mock(NotificationDeliveryLogDao.class);
        when(dao.findFirstByProviderMessageId("SM123")).thenReturn(Optional.of(row));
        NotificationChannelsProperties.Twilio twilio = new NotificationChannelsProperties.Twilio(
                "ACunit", authToken, "", "", "", "", "", callbackUrl,
                new NotificationChannelsProperties.TemplateSync(false, java.time.Duration.ofMinutes(15)));
        NotificationChannelsProperties props = new NotificationChannelsProperties("http://localhost",
                new NotificationChannelsProperties.Telegram("", "", "", ""), twilio,
                new NotificationChannelsProperties.Executor(1, 1, 1));
        return MockMvcBuilders.standaloneSetup(
                new TwilioStatusCallbackController(new DeliveryStatusService(dao), props)).build();
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = build(TOKEN, URL);
    }

    private static Map<String, String> params(String sid, String messageStatus) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("MessageSid", sid);
        p.put("MessageStatus", messageStatus);
        p.put("To", "whatsapp:+48500100200");
        return p;
    }

    private static MockHttpServletRequestBuilder request(Map<String, String> params, String signature) {
        MockHttpServletRequestBuilder b = post("/api/public/twilio/status");
        params.forEach(b::param);
        if (signature != null) {
            b.header("X-Twilio-Signature", signature);
        }
        return b;
    }

    @Test
    @DisplayName("a valid signature applies the status")
    void validSignature() throws Exception {
        Map<String, String> p = params("SM123", "delivered");
        mvc.perform(request(p, WebhookTestSigning.twilioSignature(TOKEN, URL, p))).andExpect(status().isOk());
        assertThat(row.getDeliveryStatus()).isEqualTo(ProviderDeliveryStatus.DELIVERED);
        assertThat(row.getDeliveryError()).isNull();
    }

    @Test
    @DisplayName("a failed callback stores the error code and message")
    void failedWithError() throws Exception {
        Map<String, String> p = params("SM123", "undelivered");
        p.put("ErrorCode", "30003");
        p.put("ErrorMessage", "Unreachable destination handset");
        mvc.perform(request(p, WebhookTestSigning.twilioSignature(TOKEN, URL, p))).andExpect(status().isOk());
        assertThat(row.getDeliveryStatus()).isEqualTo(ProviderDeliveryStatus.UNDELIVERED);
        assertThat(row.getDeliveryError()).isEqualTo("30003: Unreachable destination handset");
    }

    @Test
    @DisplayName("an intermediate status and an unknown SID answer 200 without changes")
    void intermediateAndUnknown() throws Exception {
        Map<String, String> sent = params("SM123", "sent");
        mvc.perform(request(sent, WebhookTestSigning.twilioSignature(TOKEN, URL, sent))).andExpect(status().isOk());
        assertThat(row.getDeliveryStatus()).isNull();
        Map<String, String> ghost = params("SMghost", "delivered");
        mvc.perform(request(ghost, WebhookTestSigning.twilioSignature(TOKEN, URL, ghost))).andExpect(status().isOk());
        assertThat(row.getDeliveryStatus()).isNull();
    }

    @Test
    @DisplayName("an invalid, missing or foreign-token signature answers 403")
    void invalidSignature() throws Exception {
        Map<String, String> p = params("SM123", "delivered");
        mvc.perform(request(p, "AAAAAAAAAAAAAAAAAAAAAAAAAAA=")).andExpect(status().isForbidden());
        mvc.perform(request(p, null)).andExpect(status().isForbidden());
        mvc.perform(request(p, WebhookTestSigning.twilioSignature("other-token", URL, p))).andExpect(status().isForbidden());
        Map<String, String> tampered = new LinkedHashMap<>(p);
        String good = WebhookTestSigning.twilioSignature(TOKEN, URL, p);
        tampered.put("MessageStatus", "failed");
        mvc.perform(request(tampered, good)).andExpect(status().isForbidden());
        assertThat(row.getDeliveryStatus()).isNull();
    }

    @Test
    @DisplayName("an unconfigured callback URL or auth token answers 403")
    void notConfigured() throws Exception {
        Map<String, String> p = params("SM123", "delivered");
        build(TOKEN, "").perform(request(p, WebhookTestSigning.twilioSignature(TOKEN, URL, p)))
                .andExpect(status().isForbidden());
        build("", URL).perform(request(p, WebhookTestSigning.twilioSignature(TOKEN, URL, p)))
                .andExpect(status().isForbidden());
    }
}

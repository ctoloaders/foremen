package com.foremen.service.notification.channel;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.foremen.testsupport.WebhookTestSigning;

/**
 * FOR-05-07c task 9.7: SendGrid signed event webhook verification (valid, invalid, stale, unconfigured).
 *
 * <p><b>Validates: Requirements 20.5</b>
 */
class SendGridEventSignatureVerifierTest {

    private static final Instant NOW = Instant.parse("2026-03-01T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final byte[] BODY = "[{\"event\":\"delivered\",\"foremen_ref\":\"r1\"}]".getBytes(StandardCharsets.UTF_8);

    private final KeyPair pair = WebhookTestSigning.generateEcKeyPair();
    private final SendGridEventSignatureVerifier verifier =
            new SendGridEventSignatureVerifier(WebhookTestSigning.publicKeyBase64(pair), CLOCK);

    private String ts(long offsetSeconds) {
        return String.valueOf(NOW.getEpochSecond() + offsetSeconds);
    }

    @Test
    @DisplayName("a correct signature over timestamp+body is accepted")
    void validSignature() {
        String ts = ts(0);
        assertThat(verifier.verify(WebhookTestSigning.sendGridSignature(pair.getPrivate(), ts, BODY), ts, BODY)).isTrue();
    }

    @Test
    @DisplayName("a timestamp 9 minutes away is still accepted")
    void withinSkew() {
        String ts = ts(-9 * 60);
        assertThat(verifier.verify(WebhookTestSigning.sendGridSignature(pair.getPrivate(), ts, BODY), ts, BODY)).isTrue();
    }

    @Test
    @DisplayName("a tampered body is rejected")
    void tamperedBody() {
        String ts = ts(0);
        String sig = WebhookTestSigning.sendGridSignature(pair.getPrivate(), ts, BODY);
        assertThat(verifier.verify(sig, ts, "[]".getBytes(StandardCharsets.UTF_8))).isFalse();
    }

    @Test
    @DisplayName("a signature made with another key is rejected")
    void wrongKey() {
        String ts = ts(0);
        KeyPair other = WebhookTestSigning.generateEcKeyPair();
        assertThat(verifier.verify(WebhookTestSigning.sendGridSignature(other.getPrivate(), ts, BODY), ts, BODY)).isFalse();
    }

    @Test
    @DisplayName("a signature over a different timestamp than the header is rejected")
    void timestampMismatch() {
        String sig = WebhookTestSigning.sendGridSignature(pair.getPrivate(), ts(0), BODY);
        assertThat(verifier.verify(sig, ts(5), BODY)).isFalse();
    }

    @Test
    @DisplayName("a correctly signed but stale (11 min old) or future timestamp is rejected")
    void staleTimestamp() {
        String old = ts(-11 * 60);
        assertThat(verifier.verify(WebhookTestSigning.sendGridSignature(pair.getPrivate(), old, BODY), old, BODY)).isFalse();
        String future = ts(11 * 60);
        assertThat(verifier.verify(WebhookTestSigning.sendGridSignature(pair.getPrivate(), future, BODY), future, BODY)).isFalse();
    }

    @Test
    @DisplayName("missing or malformed headers are rejected")
    void malformedInputs() {
        String ts = ts(0);
        String sig = WebhookTestSigning.sendGridSignature(pair.getPrivate(), ts, BODY);
        assertThat(verifier.verify(null, ts, BODY)).isFalse();
        assertThat(verifier.verify(sig, null, BODY)).isFalse();
        assertThat(verifier.verify(sig, "not-a-number", BODY)).isFalse();
        assertThat(verifier.verify("%%%not-base64%%%", ts, BODY)).isFalse();
        assertThat(verifier.verify(sig, ts, null)).isFalse();
    }

    @Test
    @DisplayName("no configured key rejects even a well-formed request and a garbage key never throws")
    void notConfigured() {
        String ts = ts(0);
        String sig = WebhookTestSigning.sendGridSignature(pair.getPrivate(), ts, BODY);
        SendGridEventSignatureVerifier blank = new SendGridEventSignatureVerifier("", CLOCK);
        assertThat(blank.isConfigured()).isFalse();
        assertThat(blank.verify(sig, ts, BODY)).isFalse();
        assertThat(new SendGridEventSignatureVerifier(null, CLOCK).verify(sig, ts, BODY)).isFalse();
        SendGridEventSignatureVerifier garbage = new SendGridEventSignatureVerifier("bm90LWEta2V5", CLOCK);
        assertThat(garbage.isConfigured()).isTrue();
        assertThat(garbage.verify(sig, ts, BODY)).isFalse();
    }
}

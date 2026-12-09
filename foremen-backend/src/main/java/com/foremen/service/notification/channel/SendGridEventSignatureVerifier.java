package com.foremen.service.notification.channel;

import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * FOR-05-07c (Requirement 20.5): verifies the SendGrid signed event webhook. The signature is ECDSA P-256
 * ({@code SHA256withECDSA}, base64 DER) over {@code timestamp + raw body}; the public key is a base64 X.509
 * value from {@code foremen.notifications.sendgrid.event-webhook-public-key}. An unset key, a missing or
 * malformed header, a timestamp more than 10 minutes away from now, or a bad signature all reject.
 */
@Component
public class SendGridEventSignatureVerifier {

    static final Duration MAX_SKEW = Duration.ofMinutes(10);

    private final String publicKeyBase64;
    private final Clock clock;

    @Autowired
    public SendGridEventSignatureVerifier(
            @Value("${foremen.notifications.sendgrid.event-webhook-public-key:}") String publicKeyBase64) {
        this(publicKeyBase64, Clock.systemUTC());
    }

    SendGridEventSignatureVerifier(String publicKeyBase64, Clock clock) {
        this.publicKeyBase64 = publicKeyBase64 == null ? "" : publicKeyBase64.trim();
        this.clock = clock;
    }

    public boolean isConfigured() {
        return !publicKeyBase64.isEmpty();
    }

    public boolean verify(String signature, String timestamp, byte[] body) {
        if (!isConfigured() || signature == null || signature.isBlank()
                || timestamp == null || timestamp.isBlank() || body == null) {
            return false;
        }
        try {
            long seconds = Long.parseLong(timestamp.trim());
            Duration age = Duration.between(Instant.ofEpochSecond(seconds), clock.instant()).abs();
            if (age.compareTo(MAX_SKEW) > 0) {
                return false;
            }
            PublicKey key = KeyFactory.getInstance("EC")
                    .generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyBase64)));
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(key);
            verifier.update(timestamp.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            verifier.update(body);
            return verifier.verify(Base64.getDecoder().decode(signature.trim()));
        } catch (Exception ex) {
            return false;
        }
    }
}

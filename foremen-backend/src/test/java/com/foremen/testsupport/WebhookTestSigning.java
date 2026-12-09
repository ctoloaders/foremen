package com.foremen.testsupport;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Test helpers that sign webhook requests the way SendGrid (ECDSA P-256) and Twilio (HMAC-SHA1) do. */
public final class WebhookTestSigning {

    private WebhookTestSigning() {
    }

    public static KeyPair generateEcKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            return generator.generateKeyPair();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Base64 X.509 (SubjectPublicKeyInfo) form, the format SendGrid publishes. */
    public static String publicKeyBase64(KeyPair pair) {
        return Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    }

    /** Base64 DER signature of {@code timestamp + body} with SHA256withECDSA. */
    public static String sendGridSignature(PrivateKey key, String timestamp, byte[] body) {
        try {
            Signature signer = Signature.getInstance("SHA256withECDSA");
            signer.initSign(key);
            signer.update(timestamp.getBytes(StandardCharsets.UTF_8));
            signer.update(body);
            return Base64.getEncoder().encodeToString(signer.sign());
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** Twilio RequestValidator-compatible signature: base64(HMAC-SHA1(token, url + sorted key+value)). */
    public static String twilioSignature(String authToken, String url, Map<String, String> params) {
        try {
            StringBuilder data = new StringBuilder(url);
            for (Map.Entry<String, String> e : new TreeMap<>(params).entrySet()) {
                data.append(e.getKey()).append(e.getValue());
            }
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(authToken.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            return Base64.getEncoder().encodeToString(mac.doFinal(data.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}

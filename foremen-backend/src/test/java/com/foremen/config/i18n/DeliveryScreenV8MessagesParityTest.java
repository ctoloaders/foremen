package com.foremen.config.i18n;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Parity test for the FOR-11-07b error keys (Requirements 21.6, 21.7 and the delivery allocation
 * validation): each key has a real, non-blank value in both the PL (default) and RU bundles.
 */
class DeliveryScreenV8MessagesParityTest {

    private static final Set<String> REQUIRED_KEYS = Set.of(
            "error.externalOrder.deliveryAllocation.invalid",
            "error.purchaseRequest.hasLiveSupply",
            "error.shipment.notDeletable",
            "error.materialAi.import.unreachable",
            "error.materialAi.import.refused",
            "error.materialAi.import.empty",
            "error.materialAi.import.unreadable",
            "error.materialAi.import.noSeller",
            "error.externalOrder.position.notInRequest",
            "error.externalOrder.position.otherRequest",
            "error.purchaseRequest.position.notReady");

    @Test
    @DisplayName("every FOR-11-07b error key has a real PL and RU message")
    void requiredKeysPresentInBothBundles() throws IOException {
        Properties pl = load("messages.properties");
        Properties ru = load("messages_ru.properties");
        for (String key : REQUIRED_KEYS) {
            assertThat(pl.getProperty(key)).as("PL value for '%s'", key)
                    .isNotNull().isNotBlank().isNotEqualTo(key);
            assertThat(ru.getProperty(key)).as("RU value for '%s'", key)
                    .isNotNull().isNotBlank().isNotEqualTo(key);
            assertThat(pl.getProperty(key)).as("PL differs from RU for '%s'", key)
                    .isNotEqualTo(ru.getProperty(key));
        }
    }

    private static Properties load(String bundle) throws IOException {
        Properties p = new Properties();
        try (InputStream in = DeliveryScreenV8MessagesParityTest.class.getClassLoader()
                .getResourceAsStream(bundle)) {
            assertThat(in).as("Bundle '%s' on classpath", bundle).isNotNull();
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return p;
    }
}

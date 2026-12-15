package com.foremen.service.gdriveimport.validate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.service.gdriveimport.validate.Tolerances.Band;
import com.foremen.service.gdriveimport.validate.Tolerances.Unit;

/**
 * FOR-05-04c task 18.2 - the minor band of {@link Tolerances} and the new configuration defaults.
 *
 * <p>Validates: Requirements 22.5, 23.1, 24.7, 25.9, 27.7
 */
class TolerancesBandTest {

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @Test
    void bandsMoney() {
        Tolerances t = new Tolerances(bd("1.00"), bd("0.01"), bd("10.00"), bd("0.10"));
        assertThat(t.band(bd("1.00"), Unit.MONEY)).isEqualTo(Band.PASS);
        assertThat(t.band(bd("-5.00"), Unit.MONEY)).isEqualTo(Band.MINOR);
        assertThat(t.band(bd("10.00"), Unit.MONEY)).isEqualTo(Band.MINOR);
        assertThat(t.band(bd("10.01"), Unit.MONEY)).isEqualTo(Band.MAJOR);
    }

    @Test
    void bandsQuantity() {
        Tolerances t = new Tolerances(bd("1.00"), bd("0.01"), bd("10.00"), bd("0.10"));
        assertThat(t.band(bd("0.01"), Unit.QUANTITY)).isEqualTo(Band.PASS);
        assertThat(t.band(bd("0.10"), Unit.QUANTITY)).isEqualTo(Band.MINOR);
        assertThat(t.band(bd("0.11"), Unit.QUANTITY)).isEqualTo(Band.MAJOR);
    }

    @Test
    void twoArgumentConstructorHasNoMinorBand() {
        Tolerances t = new Tolerances(bd("1.00"), bd("0.01"));
        assertThat(t.band(bd("1.00"), Unit.MONEY)).isEqualTo(Band.PASS);
        assertThat(t.band(bd("1.01"), Unit.MONEY)).isEqualTo(Band.MAJOR);
        assertThat(t.band(bd("0.02"), Unit.QUANTITY)).isEqualTo(Band.MAJOR);
    }

    @Test
    void minorBandBelowBaseIsRejected() {
        assertThatThrownBy(() -> new Tolerances(bd("1.00"), bd("0.01"), bd("0.50"), bd("0.10")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void propertiesDefaults() {
        GdriveImportProperties p = new GdriveImportProperties(true, null, 4, 20, DataSize.ofMegabytes(50),
                Duration.ofSeconds(60), Duration.ofHours(2), bd("1.00"), bd("0.01"), true, 1000,
                "python3", "classpath:gdrive-import/parsers", false, false);
        assertThat(p.toleranceMoneyMinor()).isEqualByComparingTo("10.00");
        assertThat(p.toleranceQuantityMinor()).isEqualByComparingTo("0.10");
        assertThat(p.roomTypeAiEnabled()).isTrue();
        assertThat(p.roomTypeMinConfidence()).isEqualTo(0.7);
        assertThat(p.decisionTimeout()).isEqualTo(Duration.ofDays(7));
        assertThat(p.decisionAuto()).isFalse();
        assertThat(p.zone()).isEqualTo("Europe/Warsaw");
        assertThat(Tolerances.from(p).moneyMinor()).isEqualByComparingTo("10.00");
    }

    @Test
    void propertiesRejectMinorBelowBase() {
        assertThatThrownBy(() -> new GdriveImportProperties(true, null, 4, 20, DataSize.ofMegabytes(50),
                Duration.ofSeconds(60), Duration.ofHours(2), bd("1.00"), bd("0.01"), true, 1000,
                "python3", "classpath:gdrive-import/parsers", false, false, null, 2,
                bd("0.50"), bd("0.10"), true, 0.7, Duration.ofDays(7), false, "Europe/Warsaw"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

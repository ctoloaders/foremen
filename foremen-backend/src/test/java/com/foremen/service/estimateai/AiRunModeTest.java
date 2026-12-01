package com.foremen.service.estimateai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.foremen.exception.ForemenApiException;

/** FOR-05-14 (Requirements 4.3, 4.5): mapping of the run mode to the job steps. */
class AiRunModeTest {

    @Test
    void stepsByMode() {
        assertThat(AiRunMode.ROOMS.runsEstimate()).isFalse();
        assertThat(AiRunMode.ESTIMATE.runsEstimate()).isTrue();
        assertThat(AiRunMode.ESTIMATE.usesExistingRooms()).isTrue();
        assertThat(AiRunMode.BOTH.runsEstimate()).isTrue();
        assertThat(AiRunMode.BOTH.usesExistingRooms()).isFalse();
    }

    @Test
    void parseIsCaseInsensitiveAndNullWhenAbsent() {
        assertThat(AiRunMode.parse(" both ")).isEqualTo(AiRunMode.BOTH);
        assertThat(AiRunMode.parse(null)).isNull();
        assertThat(AiRunMode.parse("  ")).isNull();
    }

    @Test
    void unknownValueIsRejected() {
        assertThatThrownBy(() -> AiRunMode.parse("everything")).isInstanceOf(ForemenApiException.class);
    }
}

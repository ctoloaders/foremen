package com.foremen.service.estimateai;

import java.util.Map;

import org.springframework.http.HttpStatus;

import com.foremen.exception.ForemenApiException;

/**
 * FOR-05-14 (Requirements 4.3, 4.5) - which steps an AI start request runs.
 *
 * <ul>
 *   <li>{@link #ROOMS} - rooms import only (job mode {@code ROOMS_ONLY});</li>
 *   <li>{@link #ESTIMATE} - estimate over the project's existing rooms (job mode {@code ESTIMATE},
 *       {@code useExistingRooms = true}); needs at least one room, checked server side;</li>
 *   <li>{@link #BOTH} - rooms import followed by the estimate (job mode {@code ESTIMATE},
 *       {@code useExistingRooms = false}).</li>
 * </ul>
 */
public enum AiRunMode {
    ROOMS, ESTIMATE, BOTH;

    /** {@code true} when the job plans an estimate (the FOR-05-04 job mode {@code ESTIMATE}). */
    public boolean runsEstimate() {
        return this != ROOMS;
    }

    /** {@code true} when the rooms step is skipped and the estimate is planned over existing rooms. */
    public boolean usesExistingRooms() {
        return this == ESTIMATE;
    }

    /**
     * Parses the {@code runMode} request value; {@code null} or blank gives {@code null} (not given, the caller
     * falls back to the legacy {@code mode}/{@code useExistingRooms} parameters).
     *
     * @throws ForemenApiException 400 {@code error.validation} for an unknown value
     */
    public static AiRunMode parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return valueOf(value.strip().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, "error.validation")
                    .withParams(Map.of("field", "runMode"));
        }
    }
}

package com.foremen.service.gdriveimport.roomtype;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * FOR-05-04c (Requirements 21, 22) - resolves the type of room names the deterministic resolver left open. An
 * implementation never throws for a model problem: a failed call returns an empty {@link Result} with a failure code.
 * Answers are not trusted; {@link RoomTypeAssigner} validates them against the catalogue.
 */
public interface RoomTypeDetector {

    /** Most names sent in one call (Requirement 21.2); further names are left to the rule-based fallback. */
    int MAX_NAMES = 200;
    /** Longest name sent to a model (Requirement 21.3). */
    int MAX_NAME_LENGTH = 120;

    String DISABLED = "disabled";
    String CALL_FAILED = "callFailed";
    String EMPTY_ANSWER = "emptyAnswer";
    String INVALID_JSON = "invalidJson";

    Result detect(List<String> names, List<CatalogueEntry> catalogue);

    /** {@code answers} holds an entry only for a name the detector assigned a code to; {@code failure} may be null. */
    record Result(Map<String, Detected> answers, String failure) {

        public Result {
            answers = answers == null ? Map.of() : Map.copyOf(answers);
        }

        public static Result empty() {
            return new Result(Map.of(), null);
        }

        public static Result failed(String failure) {
            return new Result(Map.of(), failure);
        }

        public Optional<Detected> answer(String name) {
            return Optional.ofNullable(answers.get(name));
        }
    }
}

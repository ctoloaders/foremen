package com.foremen.service.document.check;

import com.foremen.dao.model.ContentCheckVerdict;

/**
 * FOR-05-08 Round 11 item 6: the model step of a content check. A test replaces it with a mock; the
 * production bean is {@link GeminiContentComparer}.
 */
public interface ContentComparer {

    /** {@code false} when no model is configured; the check then reports UNCERTAIN without a call. */
    boolean available();

    /**
     * Compares the previous version with an uploaded copy.
     *
     * @throws RuntimeException when the call fails; the caller records the check as UNCERTAIN
     */
    Answer compare(byte[] previous, String previousMime, byte[] upload, String uploadMime);

    /** The model's verdict, its list of differences, and the model name that produced them. */
    record Answer(ContentCheckVerdict verdict, String differences, String model) {
    }
}

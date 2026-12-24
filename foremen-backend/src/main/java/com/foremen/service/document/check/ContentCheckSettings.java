package com.foremen.service.document.check;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * FOR-05-08 Round 11 item 6: switches of the content check.
 *
 * <ul>
 *   <li>{@code foremen.signing.content-check.block-on-mismatch} (default {@code false}): when
 *       {@code true} a MISMATCH rejects the upload with 409; when {@code false} the upload goes
 *       through and the document owner is notified.</li>
 *   <li>{@code foremen.signing.content-check.enabled} (default {@code true}): {@code false} skips
 *       the check.</li>
 *   <li>{@code foremen.signing.content-check.ai-enabled} (default {@code true}): {@code false}
 *       keeps the checksum and text steps and never calls the model.</li>
 * </ul>
 */
@Component
public class ContentCheckSettings {

    private final boolean blockOnMismatch;
    private final boolean enabled;
    private final boolean aiEnabled;

    public ContentCheckSettings(
            @Value("${foremen.signing.content-check.block-on-mismatch:false}") boolean blockOnMismatch,
            @Value("${foremen.signing.content-check.enabled:true}") boolean enabled,
            @Value("${foremen.signing.content-check.ai-enabled:true}") boolean aiEnabled) {
        this.blockOnMismatch = blockOnMismatch;
        this.enabled = enabled;
        this.aiEnabled = aiEnabled;
    }

    public boolean blockOnMismatch() {
        return blockOnMismatch;
    }

    public boolean enabled() {
        return enabled;
    }

    public boolean aiEnabled() {
        return aiEnabled;
    }
}

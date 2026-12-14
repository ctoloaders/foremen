package com.foremen.service.gdriveimport.ai;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseResult;

import java.nio.file.Path;
import java.util.List;

/**
 * FOR-05-04b (design B5) - one-shot AI re-parse of a sheet group whose script result failed the
 * validators. Never throws for a model problem: the outcome carries the failure code.
 */
public interface AiReparseClient {

    /** False when no model is available; the orchestrator then skips the re-parse. */
    boolean isEnabled();

    /**
     * @param group             the group to read again
     * @param workbook          the downloaded workbook
     * @param previous          the script result that failed, or {@code null} when the script produced none
     * @param validatorMessages the messages of the validators that failed
     */
    AiReparseOutcome reparse(ParseGroup group, Path workbook, ParseResult previous, List<String> validatorMessages);
}

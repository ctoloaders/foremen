package com.foremen.service.gdriveimport.ai;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseResult;

import java.nio.file.Path;
import java.util.List;

/** FOR-05-04b (Requirement 4.6) - wired when the AI re-parse is off; the failed group stays failed. */
public class DisabledAiReparseClient implements AiReparseClient {

    @Override
    public boolean isEnabled() {
        return false;
    }

    @Override
    public AiReparseOutcome reparse(ParseGroup group, Path workbook, ParseResult previous,
            List<String> validatorMessages) {
        return AiReparseOutcome.failed(AiReparseOutcome.DISABLED);
    }
}

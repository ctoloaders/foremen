package com.foremen.service.gdriveimport.ai;

import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseResult;

import java.nio.file.Path;
import java.util.List;

/**
 * FOR-05-04b (design B5) - AI client of the docker profile: returns the script result untouched so
 * the pipeline runs without a model. Without a previous result it fails like a bad answer.
 */
public class StubAiReparseClient implements AiReparseClient {

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public AiReparseOutcome reparse(ParseGroup group, Path workbook, ParseResult previous,
            List<String> validatorMessages) {
        if (previous == null || !previous.ok()) {
            return AiReparseOutcome.failed(AiReparseOutcome.NOT_OK);
        }
        return AiReparseOutcome.success(previous);
    }
}

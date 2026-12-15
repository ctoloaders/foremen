package com.foremen.service.gdriveimport.script.catalog;

import java.nio.file.Path;
import java.util.List;

import com.foremen.service.gdriveimport.parse.ParseGroup;

/**
 * FOR-05-04c (design B1) - generator of the docker profile: returns the given source unchanged (the
 * current seed source), so the pipeline runs without a model. Mirrors {@code StubAiReparseClient}.
 */
public class StubScriptGenerator implements ScriptGenerator {

    @Override
    public boolean isEnabled() {
        return true;
    }

    @Override
    public ScriptGenerationOutcome generate(ParseGroup group, String failingSource, List<String> failureMessages,
            Path workbook) {
        if (failingSource == null || failingSource.isBlank()) {
            return ScriptGenerationOutcome.failed(ScriptGenerationOutcome.NO_SOURCE);
        }
        return ScriptGenerationOutcome.success(failingSource);
    }
}

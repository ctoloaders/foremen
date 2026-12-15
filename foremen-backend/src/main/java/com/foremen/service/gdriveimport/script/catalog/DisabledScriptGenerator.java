package com.foremen.service.gdriveimport.script.catalog;

import java.nio.file.Path;
import java.util.List;

import com.foremen.service.gdriveimport.parse.ParseGroup;

/** FOR-05-04c (Requirement 3.7) - wired when generation is off; every call is a disabled failure. */
public class DisabledScriptGenerator implements ScriptGenerator {

    @Override
    public boolean isEnabled() {
        return false;
    }

    @Override
    public ScriptGenerationOutcome generate(ParseGroup group, String failingSource, List<String> failureMessages,
            Path workbook) {
        return ScriptGenerationOutcome.failed(ScriptGenerationOutcome.DISABLED);
    }
}

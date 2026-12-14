package com.foremen.config.gdrive;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.Duration;

/**
 * FOR-05-04b (design B8) - configuration of the Google Drive project import, bound from
 * {@code foremen.gdrive-import}. Every value is read from configuration; the import is off by
 * default ({@code enabled=false}) and the application starts without Drive credentials.
 *
 * @param enabled           master switch; when false the {@code DisabledDriveClient} is wired
 * @param credentials       service-account key path or location (same shape as image storage)
 * @param sectionPoolSize   size of the {@code gdriveImportSectionExecutor} pool
 * @param counterFlushUnits max committed units between two writes of a section's counters
 * @param maxFileSize       max size of a downloaded workbook
 * @param scriptTimeout     timeout of one Python parser run
 * @param jobTimeout        timeout of a whole import job
 * @param toleranceMoney    money tolerance of the validators
 * @param toleranceQuantity quantity tolerance of the validators
 * @param aiReparseEnabled  whether the AI re-parse fallback is used
 * @param maxAiDumpChars    max characters of a sheet dump sent to the AI
 * @param python            Python executable
 * @param scriptsDir        location of the parser scripts (extracted to a temp dir at startup)
 * @param driveStub         use the stub Drive client (docker profile)
 * @param aiStub            use the stub AI client (docker profile)
 * @param driveStubPattern  Spring resource pattern of the {@code .xlsx} files the stub Drive serves
 */
@Validated
@ConfigurationProperties(prefix = "foremen.gdrive-import")
public record GdriveImportProperties(
        @DefaultValue("false") boolean enabled,
        Credentials credentials,
        @DefaultValue("4") int sectionPoolSize,
        @DefaultValue("20") int counterFlushUnits,
        @DefaultValue("50MB") DataSize maxFileSize,
        @DefaultValue("60s") Duration scriptTimeout,
        @DefaultValue("2h") Duration jobTimeout,
        @DefaultValue("1.00") BigDecimal toleranceMoney,
        @DefaultValue("0.01") BigDecimal toleranceQuantity,
        @DefaultValue("true") boolean aiReparseEnabled,
        @DefaultValue("120000") int maxAiDumpChars,
        @DefaultValue("python3") String python,
        @DefaultValue("classpath:gdrive-import/parsers") String scriptsDir,
        @DefaultValue("false") boolean driveStub,
        @DefaultValue("false") boolean aiStub,
        @DefaultValue("classpath*:gdrive-import/stub-drive/*.xlsx") String driveStubPattern) {

    /** Without a stub pattern: the stub serves the classpath fixtures. */
    public GdriveImportProperties(boolean enabled, Credentials credentials, int sectionPoolSize,
                                  int counterFlushUnits, DataSize maxFileSize, Duration scriptTimeout,
                                  Duration jobTimeout, BigDecimal toleranceMoney, BigDecimal toleranceQuantity,
                                  boolean aiReparseEnabled, int maxAiDumpChars, String python, String scriptsDir,
                                  boolean driveStub, boolean aiStub) {
        this(enabled, credentials, sectionPoolSize, counterFlushUnits, maxFileSize, scriptTimeout, jobTimeout,
                toleranceMoney, toleranceQuantity, aiReparseEnabled, maxAiDumpChars, python, scriptsDir,
                driveStub, aiStub, null);
    }

    @ConstructorBinding
    public GdriveImportProperties {
        if (driveStubPattern == null || driveStubPattern.isBlank()) {
            driveStubPattern = "classpath*:gdrive-import/stub-drive/*.xlsx";
        }
        if (credentials == null) {
            credentials = new Credentials(null, null);
        }
        if (sectionPoolSize < 1) {
            sectionPoolSize = 4;
        }
        if (counterFlushUnits < 1) {
            counterFlushUnits = 20;
        }
    }

    /**
     * Google credentials source, same shape as the image-storage credentials.
     *
     * @param path     explicit service-account JSON key file path, or {@code null}
     * @param location resource location or {@code application-default} sentinel, or {@code null}
     */
    public record Credentials(String path, String location) {
    }
}

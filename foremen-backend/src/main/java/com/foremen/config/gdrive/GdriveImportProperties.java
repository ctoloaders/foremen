package com.foremen.config.gdrive;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.ZoneId;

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
 * @param maxScriptGenerations max AI script generations per group per job (FOR-05-04c, default 2)
 * @param toleranceMoneyMinor    upper limit of a minor money deviation (default 10.00, not below {@code toleranceMoney})
 * @param toleranceQuantityMinor upper limit of a minor quantity deviation (default 0.10, not below {@code toleranceQuantity})
 * @param roomTypeAiEnabled      whether the AI room-type detector is used (default true)
 * @param roomTypeMinConfidence  minimum detection confidence to accept a detected room type (default 0.7)
 * @param decisionTimeout        how long a job may wait in {@code AWAITING_DECISION} (default 7 days)
 * @param decisionAuto           resolve decisions at once with the recommended candidate (default false, tests only)
 * @param zone                   time zone of the import reference date (default {@code Europe/Warsaw})
 */
@Validated
@ConfigurationProperties(prefix = "foremen.gdrive-import")
public record GdriveImportProperties(
        @DefaultValue("false") boolean enabled,
        Credentials credentials,
        @DefaultValue("4") int sectionPoolSize,
        @DefaultValue("20") int counterFlushUnits,
        @DefaultValue("100MB") DataSize maxFileSize,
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
        @DefaultValue("classpath*:gdrive-import/stub-drive/*.xlsx") String driveStubPattern,
        @DefaultValue("2") int maxScriptGenerations,
        @DefaultValue("10.00") BigDecimal toleranceMoneyMinor,
        @DefaultValue("0.10") BigDecimal toleranceQuantityMinor,
        @DefaultValue("true") boolean roomTypeAiEnabled,
        @DefaultValue("0.7") double roomTypeMinConfidence,
        @DefaultValue("7d") Duration decisionTimeout,
        @DefaultValue("false") boolean decisionAuto,
        @DefaultValue("Europe/Warsaw") String zone) {

    public static final BigDecimal DEFAULT_TOLERANCE_MONEY_MINOR = new BigDecimal("10.00");
    public static final BigDecimal DEFAULT_TOLERANCE_QUANTITY_MINOR = new BigDecimal("0.10");
    public static final double DEFAULT_ROOM_TYPE_MIN_CONFIDENCE = 0.7;
    public static final Duration DEFAULT_DECISION_TIMEOUT = Duration.ofDays(7);
    public static final String DEFAULT_ZONE = "Europe/Warsaw";

    /** Default of {@code max-script-generations}: generation attempts per group per job. */
    public static final int DEFAULT_MAX_SCRIPT_GENERATIONS = 2;

    /** Without the generation budget: the default budget applies. */
    public GdriveImportProperties(boolean enabled, Credentials credentials, int sectionPoolSize,
                                  int counterFlushUnits, DataSize maxFileSize, Duration scriptTimeout,
                                  Duration jobTimeout, BigDecimal toleranceMoney, BigDecimal toleranceQuantity,
                                  boolean aiReparseEnabled, int maxAiDumpChars, String python, String scriptsDir,
                                  boolean driveStub, boolean aiStub, String driveStubPattern) {
        this(enabled, credentials, sectionPoolSize, counterFlushUnits, maxFileSize, scriptTimeout, jobTimeout,
                toleranceMoney, toleranceQuantity, aiReparseEnabled, maxAiDumpChars, python, scriptsDir,
                driveStub, aiStub, driveStubPattern, DEFAULT_MAX_SCRIPT_GENERATIONS);
    }

    /** Without the second-increment settings: their defaults apply. */
    public GdriveImportProperties(boolean enabled, Credentials credentials, int sectionPoolSize,
                                  int counterFlushUnits, DataSize maxFileSize, Duration scriptTimeout,
                                  Duration jobTimeout, BigDecimal toleranceMoney, BigDecimal toleranceQuantity,
                                  boolean aiReparseEnabled, int maxAiDumpChars, String python, String scriptsDir,
                                  boolean driveStub, boolean aiStub, String driveStubPattern,
                                  int maxScriptGenerations) {
        this(enabled, credentials, sectionPoolSize, counterFlushUnits, maxFileSize, scriptTimeout, jobTimeout,
                toleranceMoney, toleranceQuantity, aiReparseEnabled, maxAiDumpChars, python, scriptsDir,
                driveStub, aiStub, driveStubPattern, maxScriptGenerations, null, null, true,
                DEFAULT_ROOM_TYPE_MIN_CONFIDENCE, null, false, null);
    }

    /** Without a stub pattern: the stub serves the classpath fixtures. */
    public GdriveImportProperties(boolean enabled, Credentials credentials, int sectionPoolSize,
                                  int counterFlushUnits, DataSize maxFileSize, Duration scriptTimeout,
                                  Duration jobTimeout, BigDecimal toleranceMoney, BigDecimal toleranceQuantity,
                                  boolean aiReparseEnabled, int maxAiDumpChars, String python, String scriptsDir,
                                  boolean driveStub, boolean aiStub) {
        this(enabled, credentials, sectionPoolSize, counterFlushUnits, maxFileSize, scriptTimeout, jobTimeout,
                toleranceMoney, toleranceQuantity, aiReparseEnabled, maxAiDumpChars, python, scriptsDir,
                driveStub, aiStub, null, DEFAULT_MAX_SCRIPT_GENERATIONS);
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
        if (maxScriptGenerations < 0) {
            maxScriptGenerations = DEFAULT_MAX_SCRIPT_GENERATIONS;
        }
        if (toleranceMoneyMinor == null) {
            toleranceMoneyMinor = toleranceMoney == null
                    ? DEFAULT_TOLERANCE_MONEY_MINOR : DEFAULT_TOLERANCE_MONEY_MINOR.max(toleranceMoney);
        }
        if (toleranceQuantityMinor == null) {
            toleranceQuantityMinor = toleranceQuantity == null
                    ? DEFAULT_TOLERANCE_QUANTITY_MINOR : DEFAULT_TOLERANCE_QUANTITY_MINOR.max(toleranceQuantity);
        }
        if (toleranceMoney != null && toleranceMoneyMinor.compareTo(toleranceMoney) < 0) {
            throw new IllegalArgumentException("foremen.gdrive-import.tolerance-money-minor ("
                    + toleranceMoneyMinor + ") must not be below tolerance-money (" + toleranceMoney + ")");
        }
        if (toleranceQuantity != null && toleranceQuantityMinor.compareTo(toleranceQuantity) < 0) {
            throw new IllegalArgumentException("foremen.gdrive-import.tolerance-quantity-minor ("
                    + toleranceQuantityMinor + ") must not be below tolerance-quantity (" + toleranceQuantity + ")");
        }
        if (roomTypeMinConfidence < 0 || roomTypeMinConfidence > 1) {
            roomTypeMinConfidence = DEFAULT_ROOM_TYPE_MIN_CONFIDENCE;
        }
        if (decisionTimeout == null || decisionTimeout.isZero() || decisionTimeout.isNegative()) {
            decisionTimeout = DEFAULT_DECISION_TIMEOUT;
        }
        if (zone == null || zone.isBlank()) {
            zone = DEFAULT_ZONE;
        }
        ZoneId.of(zone);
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

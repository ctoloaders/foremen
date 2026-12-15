package com.foremen.service.gdriveimport.status;

/**
 * FOR-05-04c (design H1, Requirements 27.3-27.5, 27.8) - pure heuristic, no AI call. One strong signal or
 * two weak signals give {@code ACTIVE}; one weak signal gives {@code DRAFT} (ambiguous); no signal gives
 * {@code DRAFT}, and {@code undetected} when no group could be read. A user override always wins.
 */
public final class ProjectStatusDetector {

    /** Where the status came from; stored as {@code project_status_source}. */
    public enum Source {
        AUTO, USER
    }

    /**
     * @param ambiguous  exactly one weak signal and no strong one ({@code projectStatusAmbiguous})
     * @param undetected no signal group could be read ({@code projectStatusUndetected})
     */
    public record Detection(ImportProjectStatus status, Source source, boolean ambiguous, boolean undetected,
                            StatusSignals signals) {
    }

    private ProjectStatusDetector() {
    }

    /** @param override the user's choice, or {@code null} for {@code AUTO} */
    public static Detection detect(StatusSignals signals, ImportProjectStatus override) {
        StatusSignals s = signals == null ? StatusSignals.none() : signals;
        if (override != null) {
            return new Detection(override, Source.USER, false, false, s);
        }
        if (s.strongCount() >= 1 || s.weakCount() >= 2) {
            return new Detection(ImportProjectStatus.ACTIVE, Source.AUTO, false, false, s);
        }
        if (s.weakCount() == 1) {
            return new Detection(ImportProjectStatus.DRAFT, Source.AUTO, true, false, s);
        }
        boolean undetected = s.groupsRead().isEmpty();
        return new Detection(ImportProjectStatus.DRAFT, Source.AUTO, false, undetected, s);
    }
}

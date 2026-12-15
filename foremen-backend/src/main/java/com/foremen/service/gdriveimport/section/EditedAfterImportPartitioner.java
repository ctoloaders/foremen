package com.foremen.service.gdriveimport.section;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * FOR-05-04c (design A10; Requirements 12.3, 13.1, 13.2, 13.4, 16.1) - splits a section's tagged records
 * into those a delete step may remove and those it must keep because they were edited after import.
 *
 * <p>A record is edited after import when its {@code updatedDate} is strictly later than the
 * {@code finishedAt} of the job named by <b>its own</b> tag, never another job's. Untagged records are
 * never candidates (12.3). A record whose job has no {@code finishedAt} cannot be proven unedited and is kept.
 */
public final class EditedAfterImportPartitioner {

    private EditedAfterImportPartitioner() {
    }

    /** Result of {@link #partition}: records to delete and records to keep, each in input order. */
    public record Partition<T>(List<T> toDelete, List<T> kept) {
    }

    /** {@code true} when the record was modified after its owning job finished. */
    public static boolean isEditedAfterImport(LocalDateTime jobFinishedAt, LocalDateTime updatedDate) {
        if (jobFinishedAt == null) {
            return true;
        }
        return updatedDate != null && updatedDate.isAfter(jobFinishedAt);
    }

    /**
     * @param records       the section's tagged rows
     * @param importJobId   the record's {@code import_job_id}; {@code null} means untagged and the record is dropped
     * @param updatedDate   the record's last-modified timestamp
     * @param jobFinishedAt {@code finished_at} of a job by id; {@code null} when unknown or unfinished
     */
    public static <T> Partition<T> partition(List<T> records,
                                             Function<? super T, Long> importJobId,
                                             Function<? super T, LocalDateTime> updatedDate,
                                             Function<Long, LocalDateTime> jobFinishedAt) {
        List<T> toDelete = new ArrayList<>();
        List<T> kept = new ArrayList<>();
        for (T r : records) {
            Long jobId = importJobId.apply(r);
            if (jobId == null) {
                continue;
            }
            if (isEditedAfterImport(jobFinishedAt.apply(jobId), updatedDate.apply(r))) {
                kept.add(r);
            } else {
                toDelete.add(r);
            }
        }
        return new Partition<>(toDelete, kept);
    }
}

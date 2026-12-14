package com.foremen.service.gdriveimport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

import org.springframework.stereotype.Component;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-04b (Requirement 18.4) — the per-job temporary directory (downloaded workbook, script work
 * files). It is deleted when the job reaches a terminal state, including failure and cancel.
 */
@Slf4j
@Component
public class GdriveImportTempFiles {

    private final Path root;

    public GdriveImportTempFiles() {
        this(Path.of(System.getProperty("java.io.tmpdir"), "foremen-gdrive-import"));
    }

    GdriveImportTempFiles(Path root) {
        this.root = root;
    }

    /** Creates (if needed) and returns the job's temp directory. */
    public Path dir(Long jobId) {
        try {
            return Files.createDirectories(root.resolve(String.valueOf(jobId)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Deletes the job's temp directory; best effort, never throws. */
    public void cleanup(Long jobId) {
        Path dir = root.resolve(String.valueOf(jobId));
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    log.warn("Gdrive import {}: could not delete temp path {}", jobId, p.getFileName());
                }
            });
        } catch (IOException | RuntimeException e) {
            log.warn("Gdrive import {}: temp cleanup failed: {}", jobId, e.getMessage());
        }
    }
}

package com.foremen.service.gdriveimport.script;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.ScriptVersionDao;
import com.foremen.dao.model.ScriptVersionEntity;
import com.foremen.dao.model.ScriptVersionOrigin;
import com.foremen.dao.model.ScriptVersionStatus;
import com.foremen.service.gdriveimport.parse.ParseGroup;

/**
 * FOR-05-04c (Requirements 1.3, 1.4; design B2) - at startup inserts version 1 ({@code SEED},
 * {@code ACTIVE}) of every {@link ParseGroup} that has no script row yet, from the current classpath
 * script. FOR-05-04d (task 4.3): when the packaged source of a group whose ACTIVE version is a SEED
 * changes, the new source is added as the next SEED version and the old one becomes INACTIVE; groups
 * with an ACTIVE AI version are never touched. A group whose script file is missing or unreadable is
 * logged and skipped; the application still starts.
 */
@Component
public class ScriptCatalogSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ScriptCatalogSeeder.class);

    private final ScriptVersionDao dao;
    private final GdriveImportProperties props;
    private final ResourceLoader resourceLoader;

    @Autowired
    public ScriptCatalogSeeder(ScriptVersionDao dao, GdriveImportProperties props) {
        this(dao, props, new DefaultResourceLoader());
    }

    /** Test seam: custom resource loader. */
    ScriptCatalogSeeder(ScriptVersionDao dao, GdriveImportProperties props, ResourceLoader resourceLoader) {
        this.dao = dao;
        this.props = props;
        this.resourceLoader = resourceLoader;
    }

    @Override
    public void run(ApplicationArguments args) {
        seed();
    }

    /** Seeds every group without a row; returns the number of rows inserted. */
    public int seed() {
        int inserted = 0;
        for (ParseGroup group : ParseGroup.values()) {
            try {
                if (seedGroup(group)) {
                    inserted++;
                }
            } catch (RuntimeException e) {
                log.error("Script catalog seed failed for group {}: {}", group.code(), e.toString());
            }
        }
        return inserted;
    }

    /**
     * Seeds version 1 of a group without rows; for a group whose current ACTIVE version is a SEED whose
     * source differs from the packaged script, inserts the packaged source as the next SEED version
     * (ACTIVE) and marks the previous ACTIVE SEED versions INACTIVE (the existing "superseded" status).
     * Groups with an ACTIVE AI version are left alone. Concurrent startups are guarded by the unique
     * (group_code, version_no) constraint: the loser fails on insert and is logged by {@link #seed()}.
     */
    private boolean seedGroup(ParseGroup group) {
        List<ScriptVersionEntity> versions = dao.findByGroupCodeOrderByVersionNoDesc(group.code());
        String source = readSource(group);
        if (source == null) {
            return false;
        }
        if (versions.isEmpty()) {
            insertSeed(group, 1, source);
            log.info("Script catalog: seeded version 1 of group {}", group.code());
            return true;
        }
        List<ScriptVersionEntity> active = versions.stream()
                .filter(v -> v.getStatus() == ScriptVersionStatus.ACTIVE).toList();
        if (active.isEmpty()) {
            return false;
        }
        ScriptVersionEntity activeSeed = active.stream()
                .filter(v -> v.getOrigin() == ScriptVersionOrigin.SEED).findFirst().orElse(null);
        boolean aiActive = active.stream().anyMatch(v -> v.getOrigin() != ScriptVersionOrigin.SEED);
        String packaged = normalize(source);
        if (aiActive) {
            ScriptVersionEntity latestSeed = versions.stream()
                    .filter(v -> v.getOrigin() == ScriptVersionOrigin.SEED).findFirst().orElse(null);
            if (latestSeed != null && !packaged.equals(normalize(latestSeed.getSource()))) {
                log.info("Script catalog: packaged source of group {} changed but an AI version is active;"
                        + " leaving it (an admin can reset)", group.code());
            }
            return false;
        }
        if (packaged.equals(normalize(activeSeed.getSource()))) {
            // finish a half-done earlier refresh: no stale ACTIVE SEED may stay behind the newest one
            supersede(active, activeSeed);
            return false;
        }
        int next = versions.stream().mapToInt(ScriptVersionEntity::getVersionNo).max().orElse(0) + 1;
        insertSeed(group, next, source);
        supersede(active, null);
        log.info("Script catalog: packaged source of group {} changed; added SEED version {} and superseded"
                + " version {}", group.code(), next, activeSeed.getVersionNo());
        return true;
    }

    private void insertSeed(ParseGroup group, int versionNo, String source) {
        ScriptVersionEntity v = new ScriptVersionEntity();
        v.setGroupCode(group.code());
        v.setVersionNo(versionNo);
        v.setOrigin(ScriptVersionOrigin.SEED);
        v.setStatus(ScriptVersionStatus.ACTIVE);
        v.setSource(source);
        dao.save(v);
    }

    /** Marks every ACTIVE SEED version except {@code keep} INACTIVE. */
    private void supersede(List<ScriptVersionEntity> active, ScriptVersionEntity keep) {
        for (ScriptVersionEntity v : active) {
            if (v != keep && v.getOrigin() == ScriptVersionOrigin.SEED) {
                v.setStatus(ScriptVersionStatus.INACTIVE);
                dao.save(v);
            }
        }
    }

    private static String normalize(String s) {
        return s == null ? "" : s.replace("\r\n", "\n").stripTrailing();
    }

    private String readSource(ParseGroup group) {
        String file = group.code().toLowerCase(Locale.ROOT) + ".py";
        String location = props.scriptsDir().replaceAll("/+$", "");
        Resource resource = location.contains(":")
                ? resourceLoader.getResource(location + "/" + file)
                : new FileSystemResource(location + "/" + file);
        if (!resource.exists()) {
            log.error("Script catalog configuration error: no classpath script {} for group {} at {}",
                    file, group.code(), location);
            return null;
        }
        try (InputStream in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.error("Script catalog configuration error: cannot read script {} for group {}: {}",
                    file, group.code(), e.getMessage());
            return null;
        }
    }
}

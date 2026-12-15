package com.foremen.service.gdriveimport.script;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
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
 * script. An existing row is never touched. A group whose script file is missing or unreadable is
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

    private boolean seedGroup(ParseGroup group) {
        if (dao.existsByGroupCode(group.code())) {
            return false;
        }
        String source = readSource(group);
        if (source == null) {
            return false;
        }
        ScriptVersionEntity v = new ScriptVersionEntity();
        v.setGroupCode(group.code());
        v.setVersionNo(1);
        v.setOrigin(ScriptVersionOrigin.SEED);
        v.setStatus(ScriptVersionStatus.ACTIVE);
        v.setSource(source);
        dao.save(v);
        log.info("Script catalog: seeded version 1 of group {}", group.code());
        return true;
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

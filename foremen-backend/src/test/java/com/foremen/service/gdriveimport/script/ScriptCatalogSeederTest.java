package com.foremen.service.gdriveimport.script;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.util.unit.DataSize;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.dao.ScriptVersionDao;
import com.foremen.dao.model.ScriptVersionEntity;
import com.foremen.dao.model.ScriptVersionOrigin;
import com.foremen.dao.model.ScriptVersionStatus;
import com.foremen.service.gdriveimport.parse.ParseGroup;

/**
 * FOR-05-04c task 1.3 - unit tests of {@link ScriptCatalogSeeder} (Requirements 1.3, 1.4).
 */
class ScriptCatalogSeederTest {

    @TempDir
    Path scriptsDir;

    private ScriptVersionDao dao;
    /** In-memory rows keyed by group code, backing the mocked DAO. */
    private final Map<String, ScriptVersionEntity> rows = new LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        dao = mock(ScriptVersionDao.class);
        when(dao.existsByGroupCode(anyString())).thenAnswer(i -> rows.containsKey(i.<String>getArgument(0)));
        when(dao.save(any(ScriptVersionEntity.class))).thenAnswer(i -> {
            ScriptVersionEntity e = i.getArgument(0);
            rows.put(e.getGroupCode(), e);
            return e;
        });
    }

    private ScriptCatalogSeeder seeder() {
        GdriveImportProperties props = new GdriveImportProperties(true, null, 4, 20, DataSize.ofMegabytes(50),
                Duration.ofSeconds(60), Duration.ofHours(2), BigDecimal.ONE, new BigDecimal("0.01"), true,
                120000, "python3", scriptsDir.toString(), false, false);
        return new ScriptCatalogSeeder(dao, props, new org.springframework.core.io.DefaultResourceLoader());
    }

    private void writeScript(ParseGroup group, String content) throws Exception {
        Files.writeString(scriptsDir.resolve(group.code().toLowerCase(Locale.ROOT) + ".py"), content);
    }

    private void writeAll() throws Exception {
        for (ParseGroup g : ParseGroup.values()) {
            writeScript(g, "# " + g.code());
        }
    }

    @Test
    void seedsVersionOneSeedActiveForEveryGroupWithoutRow() throws Exception {
        writeAll();

        int inserted = seeder().seed();

        assertThat(inserted).isEqualTo(ParseGroup.values().length);
        ScriptVersionEntity wymiary = rows.get("WYMIARY");
        assertThat(wymiary.getVersionNo()).isEqualTo(1);
        assertThat(wymiary.getOrigin()).isEqualTo(ScriptVersionOrigin.SEED);
        assertThat(wymiary.getStatus()).isEqualTo(ScriptVersionStatus.ACTIVE);
        assertThat(wymiary.getSource()).isEqualTo("# WYMIARY");
    }

    @Test
    void rerunInsertsNothingMore() throws Exception {
        writeAll();
        ScriptCatalogSeeder seeder = seeder();
        seeder.seed();
        Set<ScriptVersionEntity> before = new HashSet<>(rows.values());

        int second = seeder.seed();

        assertThat(second).isZero();
        assertThat(rows).hasSize(ParseGroup.values().length);
        assertThat(new HashSet<>(rows.values())).isEqualTo(before);
    }

    @Test
    void existingRowWithDifferentSourceIsLeftUntouched() throws Exception {
        writeAll();
        ScriptVersionEntity existing = new ScriptVersionEntity();
        existing.setGroupCode("SUMA");
        existing.setVersionNo(3);
        existing.setOrigin(ScriptVersionOrigin.SEED);
        existing.setStatus(ScriptVersionStatus.ACTIVE);
        existing.setSource("# edited by admin");
        rows.put("SUMA", existing);

        int inserted = seeder().seed();

        assertThat(inserted).isEqualTo(ParseGroup.values().length - 1);
        assertThat(rows.get("SUMA")).isSameAs(existing);
        assertThat(existing.getSource()).isEqualTo("# edited by admin");
        assertThat(existing.getVersionNo()).isEqualTo(3);
        verify(dao, never()).save(existing);
    }

    @Test
    void missingClasspathFileIsLoggedAndDoesNotThrow() throws Exception {
        writeAll();
        Files.delete(scriptsDir.resolve("oferta.py"));
        ScriptCatalogSeeder seeder = seeder();

        assertThatCode(() -> seeder.run(null)).doesNotThrowAnyException();

        assertThat(rows).doesNotContainKey("OFERTA");
        assertThat(rows).hasSize(ParseGroup.values().length - 1);
    }

    @Test
    void daoFailureForOneGroupDoesNotStopOthers() throws Exception {
        writeAll();
        when(dao.existsByGroupCode("WYMIARY")).thenThrow(new IllegalStateException("db down"));

        int inserted = seeder().seed();

        assertThat(inserted).isEqualTo(ParseGroup.values().length - 1);
        assertThat(rows).doesNotContainKey("WYMIARY");
    }
}

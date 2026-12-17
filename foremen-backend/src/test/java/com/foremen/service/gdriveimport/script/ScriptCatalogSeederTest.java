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
    /** Every stored version (all groups, all statuses). */
    private final java.util.List<ScriptVersionEntity> all = new java.util.ArrayList<>();

    @BeforeEach
    void setUp() {
        dao = mock(ScriptVersionDao.class);
        when(dao.findByGroupCodeOrderByVersionNoDesc(anyString())).thenAnswer(i -> all.stream()
                .filter(e -> e.getGroupCode().equals(i.<String>getArgument(0)))
                .sorted(java.util.Comparator.comparingInt(ScriptVersionEntity::getVersionNo).reversed())
                .toList());
        when(dao.save(any(ScriptVersionEntity.class))).thenAnswer(i -> {
            ScriptVersionEntity e = i.getArgument(0);
            if (!all.contains(e)) {
                all.add(e);
            }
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
        existing.setStatus(ScriptVersionStatus.INACTIVE);
        existing.setSource("# edited by admin");
        rows.put("SUMA", existing);
        all.add(existing);

        int inserted = seeder().seed();

        assertThat(inserted).isEqualTo(ParseGroup.values().length - 1);
        assertThat(rows.get("SUMA")).isSameAs(existing);
        assertThat(existing.getSource()).isEqualTo("# edited by admin");
        assertThat(existing.getVersionNo()).isEqualTo(3);
        verify(dao, never()).save(existing);
    }

    private ScriptVersionEntity existing(String group, int no, ScriptVersionOrigin origin,
            ScriptVersionStatus status, String source) {
        ScriptVersionEntity e = new ScriptVersionEntity();
        e.setGroupCode(group);
        e.setVersionNo(no);
        e.setOrigin(origin);
        e.setStatus(status);
        e.setSource(source);
        all.add(e);
        rows.put(group, e);
        return e;
    }

    private long count(String group) {
        return all.stream().filter(e -> e.getGroupCode().equals(group)).count();
    }

    @Test
    void unchangedSourceDoesNothing() throws Exception {
        writeAll();
        ScriptVersionEntity v = existing("SUMA", 1, ScriptVersionOrigin.SEED, ScriptVersionStatus.ACTIVE, "# SUMA\n");
        int inserted = seeder().seed();
        assertThat(inserted).isEqualTo(ParseGroup.values().length - 1);
        verify(dao, never()).save(v);
        assertThat(count("SUMA")).isEqualTo(1);
        assertThat(v.getStatus()).isEqualTo(ScriptVersionStatus.ACTIVE);
    }

    @Test
    void changedSourceWithActiveSeedAddsNewActiveSeedAndSupersedesOld() throws Exception {
        writeAll();
        ScriptVersionEntity old = existing("SUMA", 9, ScriptVersionOrigin.SEED, ScriptVersionStatus.ACTIVE, "# old");
        old.setSuccessCount(5);
        seeder().seed();
        assertThat(count("SUMA")).isEqualTo(2);
        ScriptVersionEntity fresh = all.stream()
                .filter(e -> e.getGroupCode().equals("SUMA") && e.getVersionNo() == 10).findFirst().orElseThrow();
        assertThat(fresh).isNotSameAs(old);
        assertThat(fresh.getVersionNo()).isEqualTo(10);
        assertThat(fresh.getOrigin()).isEqualTo(ScriptVersionOrigin.SEED);
        assertThat(fresh.getStatus()).isEqualTo(ScriptVersionStatus.ACTIVE);
        assertThat(fresh.getSource()).isEqualTo("# SUMA");
        assertThat(fresh.getSuccessCount()).isZero();
        assertThat(fresh.getFailureCount()).isZero();
        assertThat(old.getStatus()).isEqualTo(ScriptVersionStatus.INACTIVE);
        assertThat(old.getSource()).isEqualTo("# old");
    }

    @Test
    void activeAiVersionIsLeftUntouched() throws Exception {
        writeAll();
        ScriptVersionEntity seed = existing("OFERTA", 1, ScriptVersionOrigin.SEED, ScriptVersionStatus.INACTIVE, "# old");
        ScriptVersionEntity ai = existing("OFERTA", 2, ScriptVersionOrigin.AI, ScriptVersionStatus.ACTIVE, "# ai");
        seeder().seed();
        assertThat(count("OFERTA")).isEqualTo(2);
        assertThat(ai.getStatus()).isEqualTo(ScriptVersionStatus.ACTIVE);
        assertThat(seed.getStatus()).isEqualTo(ScriptVersionStatus.INACTIVE);
        verify(dao, never()).save(ai);
        verify(dao, never()).save(seed);
    }

    @Test
    void secondRunAfterRefreshIsNoOp() throws Exception {
        writeAll();
        existing("SUMA", 9, ScriptVersionOrigin.SEED, ScriptVersionStatus.ACTIVE, "# old");
        ScriptCatalogSeeder seeder = seeder();
        seeder.seed();
        int second = seeder.seed();
        assertThat(second).isZero();
        assertThat(count("SUMA")).isEqualTo(2);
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
        when(dao.findByGroupCodeOrderByVersionNoDesc("WYMIARY")).thenThrow(new IllegalStateException("db down"));

        int inserted = seeder().seed();

        assertThat(inserted).isEqualTo(ParseGroup.values().length - 1);
        assertThat(rows).doesNotContainKey("WYMIARY");
    }
}

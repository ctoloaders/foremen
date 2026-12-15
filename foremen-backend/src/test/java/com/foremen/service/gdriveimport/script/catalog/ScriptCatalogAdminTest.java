package com.foremen.service.gdriveimport.script.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.foremen.config.i18n.MessageResolver;
import com.foremen.controller.ScriptCatalogController;
import com.foremen.controller.advice.ForemenControllerAdvice;
import com.foremen.dao.ScriptVersionDao;
import com.foremen.dao.model.ScriptVersionEntity;
import com.foremen.dao.model.ScriptVersionOrigin;
import com.foremen.dao.model.ScriptVersionStatus;
import com.foremen.exception.ForemenApiException;

/**
 * FOR-05-04c task 5.3 - {@link ScriptCatalogService#deactivate}/{@link ScriptCatalogService#listAll} and
 * {@link ScriptCatalogController}. The service runs against a small in-memory {@link ScriptVersionDao}
 * stand-in so the real status rules execute; the controller is exercised through MockMvc with the real
 * {@link ForemenControllerAdvice} error envelope.
 *
 * <p>Validates: Requirements 7.2, 7.3
 */
@Tag("Feature: FOR-05-04c-gdrive-import-scripts-and-section-actions, task 5.3: script admin")
class ScriptCatalogAdminTest {

    private final List<ScriptVersionEntity> store = new ArrayList<>();
    private ScriptCatalogService service;
    private MockMvc mvc;
    private long seq;

    @BeforeEach
    void setUp() {
        store.clear();
        seq = 0;
        ScriptVersionDao dao = mock(ScriptVersionDao.class);
        when(dao.findById(anyLong())).thenAnswer(i -> store.stream()
                .filter(v -> v.getId().equals(i.getArgument(0))).findFirst());
        when(dao.findByGroupCodeAndStatusOrderByVersionNoDesc(anyString(), any())).thenAnswer(i -> store.stream()
                .filter(v -> v.getGroupCode().equals(i.getArgument(0)) && v.getStatus() == i.getArgument(1))
                .sorted(Comparator.comparingInt(ScriptVersionEntity::getVersionNo).reversed()).toList());
        when(dao.findAllByOrderByGroupCodeAscVersionNoAsc()).thenAnswer(i -> store.stream()
                .sorted(Comparator.comparing(ScriptVersionEntity::getGroupCode)
                        .thenComparingInt(ScriptVersionEntity::getVersionNo)).toList());
        when(dao.save(any(ScriptVersionEntity.class))).thenAnswer(i -> i.getArgument(0));
        service = new ScriptCatalogService(dao);

        MessageResolver resolver = mock(MessageResolver.class);
        when(resolver.resolve(anyString(), any(), any())).thenAnswer(i -> i.getArgument(0));
        mvc = MockMvcBuilders.standaloneSetup(new ScriptCatalogController(service))
                .setControllerAdvice(new ForemenControllerAdvice(resolver)).build();
    }

    private ScriptVersionEntity add(String group, int no, ScriptVersionStatus status, int ok, int fail) {
        ScriptVersionEntity v = new ScriptVersionEntity();
        v.setId(++seq);
        v.setGroupCode(group);
        v.setVersionNo(no);
        v.setOrigin(ScriptVersionOrigin.AI);
        v.setStatus(status);
        v.setSource("# v" + no);
        v.setSuccessCount(ok);
        v.setFailureCount(fail);
        v.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
        store.add(v);
        return v;
    }

    @Test
    @DisplayName("deactivating the last ACTIVE version of a group is refused with 409")
    void lastActiveRefused() throws Exception {
        ScriptVersionEntity only = add("OFERTA", 1, ScriptVersionStatus.ACTIVE, 0, 0);
        add("OFERTA", 2, ScriptVersionStatus.INACTIVE, 0, 0);

        assertThatThrownBy(() -> service.deactivate(only.getId()))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getMessageCode()).isEqualTo("error.gdriveScript.lastActiveVersion");
                });
        assertThat(only.getStatus()).isEqualTo(ScriptVersionStatus.ACTIVE);

        mvc.perform(post("/api/ai-settings/gdrive-scripts/{id}/deactivate", only.getId()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("error.gdriveScript.lastActiveVersion"));
    }

    @Test
    @DisplayName("deactivating one of two ACTIVE versions leaves exactly one ACTIVE")
    void oneOfTwoDeactivated() throws Exception {
        ScriptVersionEntity a = add("DOSTAW", 1, ScriptVersionStatus.ACTIVE, 3, 1);
        ScriptVersionEntity b = add("DOSTAW", 2, ScriptVersionStatus.ACTIVE, 0, 0);
        add("OFERTA", 1, ScriptVersionStatus.ACTIVE, 0, 0);

        mvc.perform(post("/api/ai-settings/gdrive-scripts/{id}/deactivate", a.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INACTIVE"));

        assertThat(service.listAll().stream()
                .filter(v -> v.getGroupCode().equals("DOSTAW") && v.getStatus() == ScriptVersionStatus.ACTIVE))
                .containsExactly(b);
        // the group's remaining version is now the last one and cannot be deactivated
        assertThatThrownBy(() -> service.deactivate(b.getId())).isInstanceOf(ForemenApiException.class);
    }

    @Test
    @DisplayName("unknown version id is 404")
    void unknownVersion() throws Exception {
        mvc.perform(post("/api/ai-settings/gdrive-scripts/{id}/deactivate", 999))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("error.gdriveScript.notFound"));
    }

    @Test
    @DisplayName("list returns every version, ordered by group and number, with its counts")
    void listReturnsAllWithCounts() throws Exception {
        add("OFERTA", 1, ScriptVersionStatus.ACTIVE, 7, 2);
        add("DOSTAW", 2, ScriptVersionStatus.INACTIVE, 0, 5);
        add("DOSTAW", 1, ScriptVersionStatus.ACTIVE, 4, 0);

        assertThat(service.listAll()).hasSize(3);

        mvc.perform(get("/api/ai-settings/gdrive-scripts"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].groupCode").value("DOSTAW"))
                .andExpect(jsonPath("$[0].versionNo").value(1))
                .andExpect(jsonPath("$[0].successCount").value(4))
                .andExpect(jsonPath("$[1].status").value("INACTIVE"))
                .andExpect(jsonPath("$[1].failureCount").value(5))
                .andExpect(jsonPath("$[2].groupCode").value("OFERTA"))
                .andExpect(jsonPath("$[2].successCount").value(7))
                .andExpect(jsonPath("$[2].failureCount").value(2));
    }
}

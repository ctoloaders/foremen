package com.foremen.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.method.HandlerMethod;

import com.foremen.config.security.PermissionResolver;
import com.foremen.config.security.PermissionResolver.Completeness;
import com.foremen.config.security.RequiresPermission;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.gdriveimport.DisabledDriveClient;
import com.foremen.service.gdriveimport.DriveClient;
import com.foremen.service.gdriveimport.DriveFileMeta;
import com.foremen.service.gdriveimport.DriveFilePage;

/**
 * FOR-05-04b task 2.2 (Requirements 2.2, 2.3, 18.1) - permission mapping, paging and disabled
 * behaviour of {@link DriveBrowseController}. Standalone MockMvc, mocked Drive client.
 */
@DisplayName("DriveBrowseController")
class DriveBrowseControllerTest {

    private DriveClient client;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        client = mock(DriveClient.class);
        mvc = MockMvcBuilders.standaloneSetup(new DriveBrowseController(client)).build();
    }

    @Test
    @DisplayName("list is guarded with the project-creation permission and is COMPLETE")
    void permission() throws Exception {
        Method m = DriveBrowseController.class.getMethod("list", String.class, String.class, String.class);
        RequiresPermission rp = m.getAnnotation(RequiresPermission.class);
        assertThat(rp).isNotNull();
        assertThat(rp.resource()).isEqualTo("PROJECTS");
        assertThat(rp.operation()).isEqualTo("CREATE");
        HandlerMethod hm = new HandlerMethod(new DriveBrowseController(null), m);
        assertThat(new PermissionResolver().classifyCompleteness(hm)).isEqualTo(Completeness.COMPLETE);
    }

    @Test
    @DisplayName("paging: params pass through, response carries items, nextPageToken and the e-mail")
    void paging() throws Exception {
        DriveFileMeta folder = new DriveFileMeta("f1", "Projects", DriveFileMeta.MIME_FOLDER,
                Instant.parse("2026-01-02T03:04:05Z"), List.of("root"), null);
        DriveFileMeta book = new DriveFileMeta("x1", "Estimate.xlsx", DriveFileMeta.MIME_XLSX,
                null, List.of("f1"), 1234L);
        when(client.list("folder-1", "est", "tok-1")).thenReturn(new DriveFilePage(List.of(folder, book), "tok-2"));
        when(client.serviceAccountEmail()).thenReturn("sa@proj.iam.gserviceaccount.com");

        mvc.perform(get("/api/gdrive/files").param("folderId", "folder-1").param("query", "est")
                        .param("pageToken", "tok-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].id").value("f1"))
                .andExpect(jsonPath("$.items[0].isFolder").value(true))
                .andExpect(jsonPath("$.items[1].name").value("Estimate.xlsx"))
                .andExpect(jsonPath("$.items[1].isFolder").value(false))
                .andExpect(jsonPath("$.items[1].mimeType").value(DriveFileMeta.MIME_XLSX))
                .andExpect(jsonPath("$.nextPageToken").value("tok-2"))
                .andExpect(jsonPath("$.serviceAccountEmail").value("sa@proj.iam.gserviceaccount.com"));
    }

    @Test
    @DisplayName("blank params become null; last page has a null token")
    void blankParams() throws Exception {
        when(client.list(null, null, null)).thenReturn(new DriveFilePage(List.of(), null));

        mvc.perform(get("/api/gdrive/files").param("folderId", " ").param("query", ""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.nextPageToken").isEmpty())
                .andExpect(jsonPath("$.serviceAccountEmail").isEmpty());
        verify(client).list(null, null, null);
    }

    @Test
    @DisplayName("disabled: the list answers 503 error.gdrive.notConfigured")
    void disabled() {
        DriveBrowseController controller = new DriveBrowseController(new DisabledDriveClient());

        assertThatThrownBy(() -> controller.list(null, null, null))
                .isInstanceOfSatisfying(ForemenApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(e.getMessageCode()).isEqualTo("error.gdrive.notConfigured");
                });
    }
}

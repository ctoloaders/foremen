package com.foremen.controller;

import java.time.Instant;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionOperation;
import com.foremen.config.security.PermissionResource;
import com.foremen.dao.model.ScriptVersionEntity;
import com.foremen.service.gdriveimport.script.catalog.ScriptCatalogService;

/**
 * FOR-05-04c (Requirements 7.1-7.4; design B5) - admin API of the Google Drive import script catalog. Rides the
 * existing {@code AI_SETTINGS} resource (no new resource seed), like {@link AiSettingsController}.
 */
@RestController
@RequestMapping("/api/ai-settings/gdrive-scripts")
@PermissionResource("AI_SETTINGS")
public class ScriptCatalogController {

    private final ScriptCatalogService service;

    public ScriptCatalogController(ScriptCatalogService service) {
        this.service = service;
    }

    @GetMapping
    @PermissionOperation("READ")
    public List<ScriptVersionView> list() {
        return service.listAll().stream().map(ScriptVersionView::of).toList();
    }

    @PostMapping("/{id}/deactivate")
    @PermissionOperation("UPDATE")
    public ScriptVersionView deactivate(@PathVariable Long id) {
        return ScriptVersionView.of(service.deactivate(id));
    }

    public record ScriptVersionView(Long id, String groupCode, int versionNo, String origin, String status,
                                    String source, int successCount, int failureCount, Instant lastSuccessAt,
                                    Instant lastFailureAt, Instant createdAt) {

        static ScriptVersionView of(ScriptVersionEntity v) {
            return new ScriptVersionView(v.getId(), v.getGroupCode(), v.getVersionNo(), v.getOrigin().name(),
                    v.getStatus().name(), v.getSource(), v.getSuccessCount(), v.getFailureCount(),
                    v.getLastSuccessAt(), v.getLastFailureAt(), v.getCreatedAt());
        }
    }
}

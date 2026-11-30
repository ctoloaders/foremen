package com.foremen.controller;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionOperation;
import com.foremen.config.security.PermissionResource;
import com.foremen.service.ai.AiFeatureConfigService;
import com.foremen.service.ai.AiFeatureConfigService.AiFeatureView;

@RestController
@RequestMapping("/api/ai-settings")
@PermissionResource("AI_SETTINGS")
public class AiSettingsController {

    private final AiFeatureConfigService service;

    public AiSettingsController(AiFeatureConfigService service) {
        this.service = service;
    }

    @GetMapping
    @PermissionOperation("READ")
    public List<AiFeatureView> list() {
        return service.list();
    }

    @PutMapping("/{code}")
    @PermissionOperation("UPDATE")
    public AiFeatureView update(@PathVariable String code, @RequestBody UpdateRequest request) {
        return service.update(code, request.model(), request.instruction());
    }

    @PostMapping("/{code}/test")
    @PermissionOperation("UPDATE")
    public TestResponse test(@PathVariable String code, @RequestBody TestRequest request) {
        return new TestResponse(service.test(code, request.sample()));
    }

    public record UpdateRequest(String model, String instruction) {
    }

    public record TestRequest(String sample) {
    }

    public record TestResponse(String output) {
    }
}

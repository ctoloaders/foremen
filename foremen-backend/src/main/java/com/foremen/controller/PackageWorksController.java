package com.foremen.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionResource;
import com.foremen.config.security.RequiresPermission;
import com.foremen.controller.model.PackageWorksResponse;
import com.foremen.controller.model.PackageWorksSaveRequest;
import com.foremen.service.PackageWorksService;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

/**
 * FOR-05-16 (R1, R2, R6.2): the package works table. Not a CRUD resource: guarded by the existing
 * {@code PACKAGE_ASSORTMENT} permission, no new resource is seeded.
 */
@RestController
@RequestMapping("/api/assortment/package-works")
@RequiredArgsConstructor
@PermissionResource("PACKAGE_ASSORTMENT")
public class PackageWorksController {

    private final PackageWorksService service;

    @GetMapping
    @RequiresPermission(resource = "PACKAGE_ASSORTMENT", operation = "READ")
    public ResponseEntity<PackageWorksResponse> get() {
        return ResponseEntity.ok(service.get());
    }

    @PutMapping
    @RequiresPermission(resource = "PACKAGE_ASSORTMENT", operation = "UPDATE")
    public ResponseEntity<PackageWorksResponse> save(@Valid @RequestBody PackageWorksSaveRequest request) {
        return ResponseEntity.ok(service.save(request));
    }
}

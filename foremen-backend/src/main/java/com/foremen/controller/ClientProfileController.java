package com.foremen.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionResource;
import com.foremen.config.security.RequiresPermission;
import com.foremen.service.client.ClientProfileDto;
import com.foremen.service.client.ClientProfileInput;
import com.foremen.service.client.ClientProfileService;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-14 (R2.3, R2.4): client data. {@code /me} serves the CLIENT caller; {@code /by-user/{id}}
 * serves staff (and the client itself). The service enforces who may reach which profile on top of
 * the {@code CLIENT_PROFILES} matrix.
 */
@RestController
@RequestMapping("/api/client-profile")
@RequiredArgsConstructor
@PermissionResource("CLIENT_PROFILES")
public class ClientProfileController {

    private static final String RESOURCE = "CLIENT_PROFILES";

    private final ClientProfileService service;

    @GetMapping("/me")
    @RequiresPermission(resource = RESOURCE, operation = "READ")
    public ResponseEntity<ClientProfileDto> getOwn() {
        return ResponseEntity.ok(service.getOwn());
    }

    @PutMapping("/me")
    @RequiresPermission(resource = RESOURCE, operation = "UPDATE")
    public ResponseEntity<ClientProfileDto> saveOwn(@RequestBody ClientProfileInput input) {
        return ResponseEntity.ok(service.saveOwn(input));
    }

    @GetMapping("/by-user/{userId}")
    @RequiresPermission(resource = RESOURCE, operation = "READ")
    public ResponseEntity<ClientProfileDto> getByUser(@PathVariable Long userId) {
        return ResponseEntity.ok(service.getByUserId(userId));
    }

    @PutMapping("/by-user/{userId}")
    @RequiresPermission(resource = RESOURCE, operation = "UPDATE")
    public ResponseEntity<ClientProfileDto> saveByUser(@PathVariable Long userId,
                                                       @RequestBody ClientProfileInput input) {
        return ResponseEntity.ok(service.saveByUserId(userId, input));
    }
}

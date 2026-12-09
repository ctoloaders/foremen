package com.foremen.controller;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionResource;
import com.foremen.config.security.RequiresPermission;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.notification.channel.AdminNotificationChannelService;
import com.foremen.service.notification.channel.AdminNotificationChannelService.AdminUserChannelsRow;
import com.foremen.service.notification.channel.AdminNotificationChannelService.ChannelCell;
import com.foremen.service.notification.channel.ChannelPreferenceService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;

/**
 * FOR-05-07c (Requirement 21): admin management of every user's notification channels. Guarded by
 * {@code NOTIFICATION_CHANNELS_ADMIN} (ADMIN only): {@code READ} for the list, {@code UPDATE} for the switch.
 */
@RestController
@RequestMapping("/api/admin/notification-channels")
@RequiredArgsConstructor
@PermissionResource("NOTIFICATION_CHANNELS_ADMIN")
public class AdminNotificationChannelController {

    private static final String RESOURCE = "NOTIFICATION_CHANNELS_ADMIN";

    private final AdminNotificationChannelService service;
    private final ChannelPreferenceService preferenceService;

    /** Request body of {@code PUT /{userId}/{channel}}. */
    public record EnabledRequest(@NotNull Boolean enabled) {
    }

    @GetMapping
    @RequiresPermission(resource = RESOURCE, operation = "READ")
    public ResponseEntity<Page<AdminUserChannelsRow>> list(
            Pageable pageable,
            @RequestParam(name = "query", required = false) String query,
            @RequestParam(name = "role", required = false) String role) {
        return ResponseEntity.ok(service.list(query, role, pageable));
    }

    @PutMapping("/{userId}/{channel}")
    @RequiresPermission(resource = RESOURCE, operation = "UPDATE")
    public ResponseEntity<ChannelCell> setEnabled(@PathVariable Long userId, @PathVariable String channel,
                                                  @RequestBody @Valid EnabledRequest request) {
        NotificationChannel parsed = preferenceService.parseChannel(channel);
        return ResponseEntity.ok(service.setEnabled(actingUserId(), userId, parsed, request.enabled()));
    }

    private Long actingUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getName() == null || auth.getName().isBlank()) {
            throw new ForemenApiException(HttpStatus.UNAUTHORIZED, "error.auth.unauthorized");
        }
        try {
            return Long.valueOf(auth.getName().trim());
        } catch (NumberFormatException ex) {
            throw new ForemenApiException(HttpStatus.UNAUTHORIZED, "error.auth.unauthorized");
        }
    }
}

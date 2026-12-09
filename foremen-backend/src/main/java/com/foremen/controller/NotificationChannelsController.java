package com.foremen.controller;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionResource;
import com.foremen.config.security.RequiresPermission;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.notification.channel.ChannelLinkService;
import com.foremen.service.notification.channel.ChannelPreferenceService;
import com.foremen.service.notification.channel.ChannelState;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;

/**
 * FOR-05-07c (Requirements 2, 3, 5, 6, 13.1, 15.3): the acting user's own notification channel
 * preferences. Every operation uses the user id from the security context; no user id is accepted from
 * the client. Guarded by the {@code NOTIFICATION_CHANNELS} resource (granted to every role).
 */
@RestController
@RequestMapping("/api/notification-channels")
@RequiredArgsConstructor
@PermissionResource("NOTIFICATION_CHANNELS")
public class NotificationChannelsController {

    private static final String RESOURCE = "NOTIFICATION_CHANNELS";

    private final ChannelPreferenceService preferenceService;
    private final ChannelLinkService linkService;

    /** Request body of {@code PUT /{channel}}. */
    public record EnabledRequest(@NotNull Boolean enabled) {
    }

    @GetMapping
    @RequiresPermission(resource = RESOURCE, operation = "READ")
    public ResponseEntity<List<ChannelState>> list() {
        return ResponseEntity.ok(preferenceService.list(actingUserId()));
    }

    @PutMapping("/{channel}")
    @RequiresPermission(resource = RESOURCE, operation = "UPDATE")
    public ResponseEntity<ChannelState> setEnabled(@PathVariable String channel,
                                                   @RequestBody @Valid EnabledRequest request) {
        NotificationChannel parsed = preferenceService.parseChannel(channel);
        return ResponseEntity.ok(preferenceService.setEnabled(actingUserId(), parsed, request.enabled()));
    }

    @PostMapping("/{channel}/link-token")
    @RequiresPermission(resource = RESOURCE, operation = "CREATE")
    public ResponseEntity<ChannelLinkService.IssuedLink> issueLinkToken(@PathVariable String channel) {
        NotificationChannel parsed = preferenceService.parseChannel(channel);
        return ResponseEntity.ok(linkService.issue(actingUserId(), parsed));
    }

    @DeleteMapping("/{channel}/link")
    @RequiresPermission(resource = RESOURCE, operation = "DELETE")
    public ResponseEntity<Void> unlink(@PathVariable String channel) {
        NotificationChannel parsed = preferenceService.parseChannel(channel);
        preferenceService.unlink(actingUserId(), parsed);
        return ResponseEntity.noContent().build();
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

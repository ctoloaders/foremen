package com.foremen.service.notification.channel;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.foremen.dao.UserDao;
import com.foremen.dao.UserNotificationChannelDao;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.UserNotificationChannelEntity;
import com.foremen.exception.ForemenApiException;
import com.foremen.service.audit.AuditLogDao;
import com.foremen.service.audit.AuditLogEntity;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-07c (Requirement 21): admin view and control of every user's notification channels.
 *
 * <p>Reuses {@link ChannelPreferenceService} (default flag, phone normalization, provider check) and
 * {@link ChannelPolicy} (role rule) so the rules live in one place. Adds one asymmetry: TELEGRAM and
 * WHATSAPP can only be turned off by an admin. Responses never carry addresses, phones or chat ids.
 * The target user is not notified; one audit row is written per change.
 */
@Service
@RequiredArgsConstructor
public class AdminNotificationChannelService {

    static final String ADMIN_CANNOT_ENABLE = "error.notificationChannel.adminCannotEnable";
    static final String USER_NOT_FOUND = "error.entity.not.found";
    static final String AUDIT_ENTITY = "USER_NOTIFICATION_CHANNEL";

    public static final String REASON_ROLE = "ROLE";
    public static final String REASON_NO_PHONE = "NO_PHONE";
    public static final String REASON_PROVIDER_OFF = "PROVIDER_OFF";

    private final UserDao userDao;
    private final UserNotificationChannelDao channelDao;
    private final ChannelPreferenceService preferenceService;
    private final ChannelPolicy policy;
    private final AuditLogDao auditLogDao;

    /** State of one channel of one user; {@code null} fields are omitted from the JSON. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ChannelCell(boolean enabled, boolean available, Boolean linked, Boolean hasValidPhone,
                              String unavailableReason) {
    }

    /** One row of the admin table. */
    public record AdminUserChannelsRow(Long userId, String userName, String role,
                                       Map<NotificationChannel, ChannelCell> channels) {
    }

    /** Two queries per page: the users page, then one batch load of their channel rows. */
    @Transactional(readOnly = true)
    public Page<AdminUserChannelsRow> list(String query, String role, Pageable pageable) {
        String term = query == null || query.isBlank() ? null : "%" + query.trim().toLowerCase(Locale.ROOT) + "%";
        String roleCode = role == null || role.isBlank() ? null : role.trim();
        Page<UserEntity> users = userDao.searchActiveForChannelAdmin(term, roleCode, sanitize(pageable));
        List<Long> ids = users.getContent().stream().map(UserEntity::getId).toList();
        Map<Long, Map<NotificationChannel, UserNotificationChannelEntity>> rowsByUser = new java.util.HashMap<>();
        if (!ids.isEmpty()) {
            for (UserNotificationChannelEntity row : channelDao.findByUserIdIn(ids)) {
                rowsByUser.computeIfAbsent(row.getUser().getId(), k -> new EnumMap<>(NotificationChannel.class))
                        .put(row.getChannel(), row);
            }
        }
        return users.map(user -> toRow(user, rowsByUser.getOrDefault(user.getId(), Map.of())));
    }

    @Transactional
    public ChannelCell setEnabled(Long actingAdminId, Long userId, NotificationChannel channel, boolean enabled) {
        UserEntity user = userDao.findById(userId).filter(UserEntity::isActive)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, USER_NOT_FOUND, userId));
        boolean linkable = ChannelPreferenceService.isLinkable(channel);
        if (enabled) {
            if (linkable) {
                throw new ForemenApiException(HttpStatus.FORBIDDEN, ADMIN_CANNOT_ENABLE);
            }
            if (channel == NotificationChannel.SMS) {
                if (!policy.isAllowedForRole(channel, roleCode(user))) {
                    throw new ForemenApiException(HttpStatus.FORBIDDEN, ChannelPreferenceService.SMS_ROLE_FORBIDDEN);
                }
                if (ChannelPreferenceService.normalizePhone(user.getPhone()) == null) {
                    throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                            ChannelPreferenceService.PHONE_REQUIRED);
                }
                if (!preferenceService.isProviderConfigured(channel)) {
                    throw new ForemenApiException(HttpStatus.CONFLICT, ChannelPreferenceService.UNAVAILABLE);
                }
            }
        }
        UserNotificationChannelEntity row = channelDao.findByUserIdAndChannel(userId, channel).orElse(null);
        boolean before = row != null ? row.isEnabled() : ChannelPreferenceService.defaultEnabled(channel);
        if (row == null) {
            row = new UserNotificationChannelEntity();
            row.setUser(user);
            row.setChannel(channel);
        }
        row.setEnabled(enabled);
        row = channelDao.save(row);
        audit(actingAdminId, userId, channel, before, enabled);
        return toCell(user, channel, row);
    }

    private AdminUserChannelsRow toRow(UserEntity user, Map<NotificationChannel, UserNotificationChannelEntity> rows) {
        Map<NotificationChannel, ChannelCell> cells = new EnumMap<>(NotificationChannel.class);
        for (NotificationChannel channel : NotificationChannel.values()) {
            cells.put(channel, toCell(user, channel, rows.get(channel)));
        }
        return new AdminUserChannelsRow(user.getId(), user.getName(), roleCode(user), cells);
    }

    private ChannelCell toCell(UserEntity user, NotificationChannel channel, UserNotificationChannelEntity row) {
        boolean enabled = row != null ? row.isEnabled() : ChannelPreferenceService.defaultEnabled(channel);
        boolean providerOn = preferenceService.isProviderConfigured(channel);
        boolean roleOk = policy.isAllowedForRole(channel, roleCode(user));
        boolean available = providerOn && roleOk;
        Boolean linked = ChannelPreferenceService.isLinkable(channel) ? row != null && row.getAddress() != null : null;
        Boolean hasValidPhone = null;
        String reason = null;
        if (channel == NotificationChannel.SMS) {
            hasValidPhone = ChannelPreferenceService.normalizePhone(user.getPhone()) != null;
            if (!roleOk) {
                reason = REASON_ROLE;
            } else if (!hasValidPhone) {
                reason = REASON_NO_PHONE;
            } else if (!providerOn) {
                reason = REASON_PROVIDER_OFF;
            }
        } else if (!providerOn) {
            reason = REASON_PROVIDER_OFF;
        }
        return new ChannelCell(enabled, available, linked, hasValidPhone, reason);
    }

    /** Maps the public sort names to entity paths and adds an id tiebreaker; unknown sorts are dropped. */
    private static Pageable sanitize(Pageable pageable) {
        List<Sort.Order> orders = new ArrayList<>();
        for (Sort.Order order : pageable.getSort()) {
            String path = switch (order.getProperty()) {
                case "name", "userName" -> "name";
                case "role" -> "role.code";
                default -> null;
            };
            if (path != null) {
                orders.add(new Sort.Order(order.getDirection(), path));
            }
        }
        if (orders.isEmpty()) {
            orders.add(Sort.Order.asc("name"));
        }
        orders.add(Sort.Order.asc("id"));
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), Sort.by(orders));
    }

    private void audit(Long actingAdminId, Long userId, NotificationChannel channel, boolean before, boolean after) {
        AuditLogEntity log = new AuditLogEntity();
        log.setEntityClass(AUDIT_ENTITY);
        log.setEntityId(userId);
        log.setOperation("UPDATE");
        log.setPerformedBy(actingAdminId == null ? "SYSTEM" : String.valueOf(actingAdminId));
        log.setPerformedAt(LocalDateTime.now());
        log.setSnapshotBefore(snapshot(userId, channel, before));
        log.setSnapshotAfter(snapshot(userId, channel, after));
        auditLogDao.save(log);
    }

    private static String snapshot(Long userId, NotificationChannel channel, boolean enabled) {
        return "{\"userId\":" + userId + ",\"channel\":\"" + channel.name() + "\",\"enabled\":" + enabled + "}";
    }

    private static String roleCode(UserEntity user) {
        return user.getRole() == null ? null : user.getRole().getCode();
    }
}

package com.foremen.service.notification.channel;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.UserDao;
import com.foremen.dao.UserNotificationChannelDao;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.UserNotificationChannelEntity;
import com.foremen.exception.ForemenApiException;

import lombok.RequiredArgsConstructor;

/**
 * FOR-05-07c (Requirements 2, 3, 4): per-user channel preferences.
 *
 * <p>A missing row means the default (EMAIL on, the others off); a row is created lazily on the first
 * change. All methods act on the given user only (the caller passes the id taken from the JWT).
 */
@Service
@RequiredArgsConstructor
public class ChannelPreferenceService {

    static final String IN_APP_LOCKED = "error.notificationChannel.inAppLocked";
    static final String UNKNOWN_CHANNEL = "error.notificationChannel.unknownChannel";
    static final String NOT_LINKED = "error.notificationChannel.notLinked";
    static final String PHONE_REQUIRED = "error.notificationChannel.phoneRequired";
    static final String UNAVAILABLE = "error.notificationChannel.unavailable";
    static final String SMS_ROLE_FORBIDDEN = "error.notificationChannel.smsRoleForbidden";

    private static final Pattern E164 = Pattern.compile("^\\+[1-9]\\d{7,14}$");
    private static final String WHATSAPP_PREFIX = "whatsapp:";
    /** Local Polish numbers (9 digits, no country code) are completed with this prefix. */
    private static final String DEFAULT_COUNTRY_PREFIX = "+48";

    private final UserNotificationChannelDao channelDao;
    private final UserDao userDao;
    private final ChannelPolicy policy;
    private final NotificationChannelsProperties properties;

    /** Parses a path value; {@code IN_APP} gives 400 inAppLocked, anything unknown 400 unknownChannel. */
    public NotificationChannel parseChannel(String value) {
        if (value != null && "IN_APP".equalsIgnoreCase(value.trim())) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, IN_APP_LOCKED);
        }
        if (value != null) {
            for (NotificationChannel c : NotificationChannel.values()) {
                if (c.name().equalsIgnoreCase(value.trim())) {
                    return c;
                }
            }
        }
        throw new ForemenApiException(HttpStatus.BAD_REQUEST, UNKNOWN_CHANNEL);
    }

    /** Channels the user may use (SMS only for allowed roles), in enum order. */
    @Transactional(readOnly = true)
    public List<ChannelState> list(Long actingUserId) {
        UserEntity user = loadUser(actingUserId);
        String role = roleCode(user);
        Map<NotificationChannel, UserNotificationChannelEntity> rows = rowsByChannel(actingUserId);
        List<ChannelState> result = new ArrayList<>();
        for (NotificationChannel channel : NotificationChannel.values()) {
            if (!policy.isAllowedForRole(channel, role)) {
                continue;
            }
            result.add(toState(user, channel, rows.get(channel)));
        }
        return result;
    }

    @Transactional
    public ChannelState setEnabled(Long actingUserId, NotificationChannel channel, boolean enabled) {
        UserEntity user = loadUser(actingUserId);
        requireRole(user, channel);
        UserNotificationChannelEntity row = channelDao.findByUserIdAndChannel(actingUserId, channel).orElse(null);
        if (enabled) {
            if (!isProviderConfigured(channel)) {
                throw new ForemenApiException(HttpStatus.CONFLICT, UNAVAILABLE);
            }
            if (isLinkable(channel) && (row == null || row.getAddress() == null)) {
                throw new ForemenApiException(HttpStatus.CONFLICT, NOT_LINKED);
            }
            if (channel == NotificationChannel.SMS && normalizePhone(user.getPhone()) == null) {
                throw new ForemenApiException(HttpStatus.UNPROCESSABLE_ENTITY, PHONE_REQUIRED);
            }
        }
        if (row == null) {
            row = new UserNotificationChannelEntity();
            row.setUser(user);
            row.setChannel(channel);
        }
        row.setEnabled(enabled);
        row = channelDao.save(row);
        return toState(user, channel, row);
    }

    /** Removes the Telegram/WhatsApp binding and switches the channel off (Requirement 5.x unlink). */
    @Transactional
    public ChannelState unlink(Long actingUserId, NotificationChannel channel) {
        UserEntity user = loadUser(actingUserId);
        requireRole(user, channel);
        if (!isLinkable(channel)) {
            throw new ForemenApiException(HttpStatus.BAD_REQUEST, UNKNOWN_CHANNEL);
        }
        UserNotificationChannelEntity row = channelDao.findByUserIdAndChannel(actingUserId, channel).orElse(null);
        if (row != null) {
            row.setAddress(null);
            row.setLinkedAt((LocalDateTime) null);
            row.setEnabled(false);
            row = channelDao.save(row);
        }
        return toState(user, channel, row);
    }

    /** Effective enabled flag: the row if present, otherwise the default (only EMAIL is on). */
    public static boolean defaultEnabled(NotificationChannel channel) {
        return channel == NotificationChannel.EMAIL;
    }

    /**
     * Normalizes a phone to E.164 or returns {@code null} when it cannot be a valid number: spaces, dashes,
     * dots and brackets are dropped, a leading {@code 00} becomes {@code +}, and a bare 9-digit number is
     * treated as Polish.
     */
    public static String normalizePhone(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim().replaceAll("[\\s\\-.()]", "");
        if (s.isEmpty()) {
            return null;
        }
        if (s.startsWith("00")) {
            s = "+" + s.substring(2);
        } else if (!s.startsWith("+") && s.matches("\\d{9}")) {
            s = DEFAULT_COUNTRY_PREFIX + s;
        }
        return E164.matcher(s).matches() ? s : null;
    }

    /** {@code +48 ••• ••• 123}: country prefix and last three digits only. */
    public static String maskPhone(String e164) {
        if (e164 == null || e164.length() < 7) {
            return null;
        }
        return e164.substring(0, 3) + " ••• ••• " + e164.substring(e164.length() - 3);
    }

    /** {@code a***@example.com}. */
    public static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }

    private ChannelState toState(UserEntity user, NotificationChannel channel, UserNotificationChannelEntity row) {
        boolean linkable = isLinkable(channel);
        boolean linked = switch (channel) {
            case EMAIL -> user.getEmail() != null && !user.getEmail().isBlank();
            case SMS -> normalizePhone(user.getPhone()) != null;
            default -> row != null && row.getAddress() != null;
        };
        boolean enabled = row != null ? row.isEnabled() : defaultEnabled(channel);
        return new ChannelState(channel, enabled, linked, maskedAddress(user, channel, row),
                isProviderConfigured(channel) && policy.isAllowedForRole(channel, roleCode(user)), linkable);
    }

    private String maskedAddress(UserEntity user, NotificationChannel channel, UserNotificationChannelEntity row) {
        return switch (channel) {
            case EMAIL -> maskEmail(user.getEmail());
            case SMS -> maskPhone(normalizePhone(user.getPhone()));
            case WHATSAPP -> {
                if (row == null || row.getAddress() == null) {
                    yield null;
                }
                String number = row.getAddress().startsWith(WHATSAPP_PREFIX)
                        ? row.getAddress().substring(WHATSAPP_PREFIX.length()) : row.getAddress();
                yield maskPhone(number);
            }
            default -> null; // Telegram chat id is never exposed (Requirement 13.3)
        };
    }

    /** Shared with the admin screen (Requirement 21): is the provider of this channel configured. */
    boolean isProviderConfigured(NotificationChannel channel) {
        return switch (channel) {
            case EMAIL -> true;
            case TELEGRAM -> properties.telegram().configured();
            case WHATSAPP -> properties.twilio().whatsappConfigured();
            case SMS -> properties.twilio().smsConfigured();
        };
    }

    static boolean isLinkable(NotificationChannel channel) {
        return channel == NotificationChannel.TELEGRAM || channel == NotificationChannel.WHATSAPP;
    }

    private void requireRole(UserEntity user, NotificationChannel channel) {
        if (!policy.isAllowedForRole(channel, roleCode(user))) {
            throw new ForemenApiException(HttpStatus.FORBIDDEN, SMS_ROLE_FORBIDDEN);
        }
    }

    private Map<NotificationChannel, UserNotificationChannelEntity> rowsByChannel(Long userId) {
        Map<NotificationChannel, UserNotificationChannelEntity> map = new EnumMap<>(NotificationChannel.class);
        for (UserNotificationChannelEntity row : channelDao.findByUserId(userId)) {
            map.put(row.getChannel(), row);
        }
        return map;
    }

    private UserEntity loadUser(Long id) {
        return userDao.findById(id)
                .orElseThrow(() -> new ForemenApiException(HttpStatus.NOT_FOUND, "error.entity.not.found", id));
    }

    private static String roleCode(UserEntity user) {
        return user.getRole() == null ? null : user.getRole().getCode();
    }
}

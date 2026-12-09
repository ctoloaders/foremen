package com.foremen.service.notification.channel;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.foremen.dao.NotificationDao;
import com.foremen.dao.UserNotificationChannelDao;
import com.foremen.dao.model.DeliveryStatus;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.NotificationEntity;
import com.foremen.dao.model.UserEntity;
import com.foremen.dao.model.UserNotificationChannelEntity;

import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-07c (Requirements 7.3, 7.5, 7.6, 7.9, 7.10, 10.1): delivers one stored notification through
 * every available external channel. Deliberately not {@code @Transactional}: the data is loaded in a
 * short read-only transaction, each send runs outside any transaction, and each log row has its own
 * transaction ({@link DeliveryLogWriter}). A failing channel never affects the others, and nothing
 * is retried.
 */
@Slf4j
@Service
public class NotificationFanOutService {

    private final NotificationDao notificationDao;
    private final UserNotificationChannelDao channelDao;
    private final ChannelPolicy policy;
    private final ChannelMessageComposer composer;
    private final DeliveryLogWriter logWriter;
    private final List<NotificationChannelSender> senders;
    private final TransactionTemplate readTx;

    public NotificationFanOutService(NotificationDao notificationDao, UserNotificationChannelDao channelDao,
                                     ChannelPolicy policy, ChannelMessageComposer composer,
                                     DeliveryLogWriter logWriter, List<NotificationChannelSender> senders,
                                     PlatformTransactionManager txManager) {
        this.notificationDao = notificationDao;
        this.channelDao = channelDao;
        this.policy = policy;
        this.composer = composer;
        this.logWriter = logWriter;
        this.senders = senders;
        this.readTx = new TransactionTemplate(txManager);
        this.readTx.setReadOnly(true);
    }

    /** Snapshot loaded once so senders run outside a persistence context. */
    private record Context(NotificationEntity notification, UserEntity recipient, String roleCode,
                           Map<NotificationChannel, UserNotificationChannelEntity> rows) { }

    /** Never throws. */
    public void deliver(Long notificationId) {
        try {
            doDeliver(notificationId);
        } catch (Throwable ex) {
            log.warn("notification fan-out failed id={}", notificationId, ex);
        }
    }

    private void doDeliver(Long notificationId) {
        Context ctx = readTx.execute(status -> load(notificationId));
        if (ctx == null) {
            return;
        }
        UserEntity user = ctx.recipient();
        NotificationEntity n = ctx.notification();
        Locale locale = user.getLocale();
        ChannelMessageComposer.ComposedMessage composed =
                composer.compose(n.getTitle(), n.getBody(), n.getDeepLink(), locale);
        RenderedMessage message = new RenderedMessage(n.getType(), n.getParams(), locale, composed);

        for (NotificationChannelSender sender : senders) {
            NotificationChannel channel = sender.channel();
            ChannelAddress address;
            try {
                address = availableAddress(ctx, sender);
            } catch (Throwable ex) {
                log.warn("availability check of {} failed for notification {}", channel, notificationId, ex);
                continue;
            }
            if (address == null) {
                continue; // not available: no attempt, no log row (R7.10)
            }
            SendResult result;
            try {
                result = sender.send(user, address, message);
                if (result == null) {
                    result = SendResult.failed("sender returned no result");
                }
            } catch (Throwable ex) {
                log.warn("channel {} failed for notification {}", channel, notificationId, ex);
                result = SendResult.failed(ProviderErrors.describe(ex));
            }
            String sent = result.sentText() != null ? result.sentText() : composed.text();
            safeWrite(notificationId, user.getId(), channel,
                    result.success() ? DeliveryStatus.SENT : DeliveryStatus.FAILED,
                    sent, result.success() ? null : result.errorMessage(),
                    result.success() ? result.providerMessageId() : null);
        }
    }

    /** A log failure (including a rollback at commit of the REQUIRES_NEW transaction) never propagates (R10.2). */
    private void safeWrite(Long notificationId, Long userId, NotificationChannel channel, DeliveryStatus status,
                           String body, String errorMessage, String providerMessageId) {
        try {
            logWriter.write(notificationId, userId, channel, status, body, errorMessage, providerMessageId);
        } catch (Throwable ex) {
            log.warn("delivery log write failed notification={} channel={}", notificationId, channel, ex);
        }
    }

    private Context load(Long notificationId) {
        NotificationEntity n = notificationDao.findById(notificationId).orElse(null);
        if (n == null || n.getRecipient() == null) {
            return null;
        }
        UserEntity user = n.getRecipient();
        String role = user.getRole() == null ? null : user.getRole().getCode();
        Map<NotificationChannel, UserNotificationChannelEntity> rows = new EnumMap<>(NotificationChannel.class);
        for (UserNotificationChannelEntity row : channelDao.findByUserId(user.getId())) {
            rows.put(row.getChannel(), row);
        }
        return new Context(n, user, role, rows);
    }

    /**
     * The availability check of the design: configured, role allowed, enabled (row or default), linked
     * address for Telegram/WhatsApp, valid phone for SMS, e-mail present. Returns the address to use,
     * or {@code null} when the channel is not available (skipped without a log row).
     */
    private ChannelAddress availableAddress(Context ctx, NotificationChannelSender sender) {
        NotificationChannel channel = sender.channel();
        if (!sender.isConfigured() || !policy.isAllowedForRole(channel, ctx.roleCode())) {
            return null;
        }
        UserNotificationChannelEntity row = ctx.rows().get(channel);
        boolean enabled = row != null ? row.isEnabled() : ChannelPreferenceService.defaultEnabled(channel);
        if (!enabled) {
            return null;
        }
        UserEntity user = ctx.recipient();
        return switch (channel) {
            case EMAIL -> user.getEmail() == null || user.getEmail().isBlank() ? null : ChannelAddress.NONE;
            case SMS -> ChannelPreferenceService.normalizePhone(user.getPhone()) == null
                    ? null : ChannelAddress.NONE;
            case TELEGRAM, WHATSAPP -> row == null || row.getAddress() == null || row.getAddress().isBlank()
                    ? null : new ChannelAddress(row.getAddress());
        };
    }
}

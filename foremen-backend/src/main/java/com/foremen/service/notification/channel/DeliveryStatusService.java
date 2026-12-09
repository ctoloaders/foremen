package com.foremen.service.notification.channel;

import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.NotificationDeliveryLogDao;
import com.foremen.dao.model.NotificationDeliveryLogEntity;
import com.foremen.dao.model.ProviderDeliveryStatus;

/**
 * FOR-05-07c (Requirements 20.7-20.10): applies a provider delivery-status event to the delivery log.
 * Rules: a stored final status is never replaced by DEFERRED; among finals an event older than the
 * stored {@code delivery_status_at} is ignored; an identical event is a no-op; an unknown reference
 * is ignored. Never throws per event.
 */
@Service("providerDeliveryStatusService") // com.foremen.service.DeliveryStatusService already owns the default bean name
public class DeliveryStatusService {

    private static final Logger log = LoggerFactory.getLogger(DeliveryStatusService.class);

    /** Outcome of one {@link #apply} call. */
    public enum Result {
        /** The row was updated. */
        APPLIED,
        /** The row exists, but the event was stale, a duplicate, or would downgrade a final status. */
        IGNORED,
        /** No row has this provider message id. */
        UNKNOWN_REFERENCE,
        /** Processing failed; the event was swallowed. */
        ERROR
    }

    private final NotificationDeliveryLogDao dao;

    public DeliveryStatusService(NotificationDeliveryLogDao dao) {
        this.dao = dao;
    }

    /** SendGrid event name to status; empty for events that carry no delivery outcome (open, click, processed). */
    public static Optional<ProviderDeliveryStatus> fromSendGridEvent(String event) {
        if (event == null) {
            return Optional.empty();
        }
        return switch (event.trim().toLowerCase(Locale.ROOT)) {
            case "delivered" -> Optional.of(ProviderDeliveryStatus.DELIVERED);
            case "deferred" -> Optional.of(ProviderDeliveryStatus.DEFERRED);
            case "bounce" -> Optional.of(ProviderDeliveryStatus.BOUNCED);
            case "dropped" -> Optional.of(ProviderDeliveryStatus.DROPPED);
            case "spamreport" -> Optional.of(ProviderDeliveryStatus.SPAM_REPORT);
            default -> Optional.empty();
        };
    }

    /** Twilio MessageStatus to status; empty for intermediate states (queued, sending, sent, accepted). */
    public static Optional<ProviderDeliveryStatus> fromTwilioStatus(String status) {
        if (status == null) {
            return Optional.empty();
        }
        return switch (status.trim().toLowerCase(Locale.ROOT)) {
            case "delivered", "read" -> Optional.of(ProviderDeliveryStatus.DELIVERED);
            case "undelivered" -> Optional.of(ProviderDeliveryStatus.UNDELIVERED);
            case "failed" -> Optional.of(ProviderDeliveryStatus.FAILED);
            default -> Optional.empty();
        };
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Result apply(String providerMessageId, ProviderDeliveryStatus status, OffsetDateTime eventTime,
            String error) {
        try {
            if (providerMessageId == null || providerMessageId.isBlank() || status == null) {
                return Result.UNKNOWN_REFERENCE;
            }
            Optional<NotificationDeliveryLogEntity> found = dao.findFirstByProviderMessageId(providerMessageId);
            if (found.isEmpty()) {
                return Result.UNKNOWN_REFERENCE;
            }
            NotificationDeliveryLogEntity row = found.get();
            OffsetDateTime at = eventTime != null ? eventTime : OffsetDateTime.now();
            // A DELIVERED event carries no error (a SendGrid "response" such as "250 2.0.0 OK" is not one);
            // storing null also clears an error left by an earlier non-final or final status.
            String cleanError = status == ProviderDeliveryStatus.DELIVERED || error == null || error.isBlank()
                    ? null
                    : ProviderErrors.sanitize(error);

            ProviderDeliveryStatus stored = row.getDeliveryStatus();
            OffsetDateTime storedAt = row.getDeliveryStatusAt();
            if (stored != null) {
                if (stored.isFinal() && !status.isFinal()) {
                    return Result.IGNORED;
                }
                // Two events of the same kind: the older one loses. A final over a stored DEFERRED always wins.
                boolean sameKind = stored.isFinal() == status.isFinal();
                if (sameKind && storedAt != null && at.isBefore(storedAt)) {
                    return Result.IGNORED;
                }
                if (stored == status && storedAt != null && at.isEqual(storedAt)
                        && java.util.Objects.equals(cleanError, row.getDeliveryError())) {
                    return Result.IGNORED;
                }
            }
            row.setDeliveryStatus(status);
            row.setDeliveryStatusAt(at);
            row.setDeliveryError(cleanError);
            dao.save(row);
            return Result.APPLIED;
        } catch (RuntimeException ex) {
            log.warn("Delivery status event failed: providerMessageId={}, status={}", providerMessageId, status);
            return Result.ERROR;
        }
    }
}

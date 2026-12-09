package com.foremen.service.notification.channel;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.foremen.dao.NotificationDeliveryLogDao;
import com.foremen.dao.model.DeliveryStatus;
import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.NotificationDeliveryLogEntity;
import com.foremen.dao.model.NotificationEntity;
import com.foremen.dao.model.UserEntity;

import jakarta.persistence.EntityManager;
import lombok.extern.slf4j.Slf4j;

/**
 * FOR-05-07c (Requirements 10.1, 10.2): writes one delivery log row in its own transaction. A failure
 * here is logged and never propagates.
 */
@Slf4j
@Component
public class DeliveryLogWriter {

    private static final int MAX_ERROR = 1000;
    private static final int MAX_PROVIDER_ID = 100;

    private final NotificationDeliveryLogDao logDao;
    private final EntityManager entityManager;

    public DeliveryLogWriter(NotificationDeliveryLogDao logDao, EntityManager entityManager) {
        this.logDao = logDao;
        this.entityManager = entityManager;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void write(Long notificationId, Long userId, NotificationChannel channel, DeliveryStatus status,
                      String body, String errorMessage, String providerMessageId) {
        try {
            NotificationDeliveryLogEntity row = new NotificationDeliveryLogEntity();
            row.setNotification(notificationId == null ? null
                    : entityManager.getReference(NotificationEntity.class, notificationId));
            row.setUser(entityManager.getReference(UserEntity.class, userId));
            row.setChannel(channel);
            row.setStatus(status);
            row.setBody(body == null ? "" : body);
            row.setErrorMessage(errorMessage == null ? null
                    : errorMessage.length() > MAX_ERROR ? errorMessage.substring(0, MAX_ERROR) : errorMessage);
            row.setProviderMessageId(providerMessageId == null || providerMessageId.isBlank() ? null
                    : providerMessageId.length() > MAX_PROVIDER_ID ? providerMessageId.substring(0, MAX_PROVIDER_ID)
                    : providerMessageId);
            logDao.save(row);
            entityManager.flush();
        } catch (RuntimeException ex) {
            log.warn("delivery log write failed notification={} user={} channel={}",
                    notificationId, userId, channel, ex);
        }
    }
}

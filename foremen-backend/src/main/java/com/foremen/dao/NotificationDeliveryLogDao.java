package com.foremen.dao;

import java.util.Optional;

import org.springframework.stereotype.Repository;

import com.foremen.dao.model.NotificationDeliveryLogEntity;

/** FOR-05-07c (Requirement 10.1): delivery log; specification support for the admin table filters. */
@Repository
public interface NotificationDeliveryLogDao extends AdminDao<NotificationDeliveryLogEntity, Long> {

    /** Requirement 20: webhook lookup by SendGrid foremen_ref or Twilio SID. */
    Optional<NotificationDeliveryLogEntity> findFirstByProviderMessageId(String providerMessageId);
}

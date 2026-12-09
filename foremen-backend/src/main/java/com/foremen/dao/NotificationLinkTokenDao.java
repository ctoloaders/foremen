package com.foremen.dao;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Repository;

import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.NotificationLinkTokenEntity;

/** FOR-05-07c (Requirement 5.2): one-time link tokens (hash only). */
@Repository
public interface NotificationLinkTokenDao extends AdminDao<NotificationLinkTokenEntity, Long> {

    Optional<NotificationLinkTokenEntity> findByTokenHash(String tokenHash);

    /** Unused tokens of the user/channel, used to invalidate previous ones on re-issue. */
    List<NotificationLinkTokenEntity> findByUserIdAndChannelAndUsedAtIsNull(Long userId, NotificationChannel channel);

    /** Tokens issued since {@code since}, for the issue rate limit. */
    long countByUserIdAndChannelAndCreatedAtAfter(Long userId, NotificationChannel channel, LocalDateTime since);
}

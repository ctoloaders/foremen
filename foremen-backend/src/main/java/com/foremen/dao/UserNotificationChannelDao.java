package com.foremen.dao;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Repository;

import com.foremen.dao.model.NotificationChannel;
import com.foremen.dao.model.UserNotificationChannelEntity;

/** FOR-05-07c (Requirement 2.1): per-user channel preferences. */
@Repository
public interface UserNotificationChannelDao extends AdminDao<UserNotificationChannelEntity, Long> {

    List<UserNotificationChannelEntity> findByUserId(Long userId);

    /** FOR-05-07c (Requirement 21.2): one batch load of the channel rows of a page of users. */
    List<UserNotificationChannelEntity> findByUserIdIn(java.util.Collection<Long> userIds);

    Optional<UserNotificationChannelEntity> findByUserIdAndChannel(Long userId, NotificationChannel channel);

    Optional<UserNotificationChannelEntity> findByChannelAndAddress(NotificationChannel channel, String address);
}

package com.foremen.service;

import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import com.foremen.dao.NotificationDeliveryLogDao;
import com.foremen.dao.model.NotificationDeliveryLogEntity;
import com.foremen.service.model.NotificationDeliveryLogServiceExtendedModel;
import com.foremen.service.model.NotificationDeliveryLogServiceModel;
import com.foremen.service.model.mapper.NotificationDeliveryLogServiceMapper;

import jakarta.persistence.EntityManager;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * FOR-05-07c (Requirements 10.4, 11.1, 11.4, 11.6): read-only admin service over the notification
 * delivery log. Filters (user, channel, status, text, date) come from the generic {@code query}
 * parser; the log is not project-scoped. Newest rows first unless the client sorts.
 */
@Service
@RequiredArgsConstructor
@Getter
public class NotificationDeliveryLogService implements ReadOnlyAdminService<
        NotificationDeliveryLogServiceModel, NotificationDeliveryLogServiceExtendedModel,
        NotificationDeliveryLogEntity, Long> {

    private final NotificationDeliveryLogDao readDao;
    private final NotificationDeliveryLogServiceMapper mapper;
    private final EntityManager entityManager;
    private final Class<NotificationDeliveryLogEntity> daoModelClass = NotificationDeliveryLogEntity.class;

    @Override
    public Sort getDefaultSort() {
        return Sort.by(Sort.Direction.DESC, "createdAt");
    }
}

package com.foremen.controller;

import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.foremen.config.security.PermissionResource;
import com.foremen.dao.model.NotificationDeliveryLogEntity;
import com.foremen.service.NotificationDeliveryLogService;
import com.foremen.service.ReadOnlyAdminService;
import com.foremen.service.model.NotificationDeliveryLogServiceExtendedModel;
import com.foremen.service.model.NotificationDeliveryLogServiceModel;

import lombok.RequiredArgsConstructor;

/** FOR-05-07c (Requirements 11.1, 15.3): read-only delivery log, ADMIN READ via the permission matrix. */
@RestController
@RequestMapping("/api/notification-delivery-log")
@RequiredArgsConstructor
@PermissionResource("NOTIFICATION_DELIVERY_LOG")
public class NotificationDeliveryLogController implements AdminReadOnlyController<
        NotificationDeliveryLogServiceModel, NotificationDeliveryLogServiceExtendedModel,
        NotificationDeliveryLogEntity, Long> {

    private final NotificationDeliveryLogService service;

    @Override
    public ReadOnlyAdminService<NotificationDeliveryLogServiceModel, NotificationDeliveryLogServiceExtendedModel,
            NotificationDeliveryLogEntity, Long> getService() {
        return service;
    }
}

package com.foremen.controller;

import com.foremen.config.security.PermissionResource;
import com.foremen.controller.model.*;
import com.foremen.controller.model.mapper.WorkExecutorControllerMapper;
import com.foremen.dao.model.WorkExecutorEntity;
import com.foremen.mapper.ControllerToServiceMapper;
import com.foremen.service.AdminService;
import com.foremen.service.WorkExecutorService;
import com.foremen.service.model.WorkExecutorServiceExtendedModel;
import com.foremen.service.model.WorkExecutorServiceModel;
import com.foremen.service.model.mapper.AuditServiceMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** FOR-05-14 R1.2: work executor directory CRUD, guarded by the ABAC resource {@code WORK_EXECUTORS}. */
@RestController
@RequestMapping("/api/work-executors")
@RequiredArgsConstructor
@PermissionResource("WORK_EXECUTORS")
public class WorkExecutorController implements AdminController<
        WorkExecutorServiceModel,
        WorkExecutorServiceExtendedModel,
        WorkExecutorDtoModel,
        WorkExecutorDtoExtendedModel,
        WorkExecutorEntity,
        Long,
        WorkExecutorCreateRequest,
        WorkExecutorCreateResponse,
        WorkExecutorUpdateRequest,
        WorkExecutorUpdateResponse> {

    private final WorkExecutorService service;
    private final WorkExecutorControllerMapper controllerMapper;
    private final AuditServiceMapper auditServiceMapper;

    @Override
    public ControllerToServiceMapper<WorkExecutorServiceModel, WorkExecutorServiceExtendedModel,
            WorkExecutorDtoModel, WorkExecutorDtoExtendedModel,
            WorkExecutorCreateRequest, WorkExecutorCreateResponse,
            WorkExecutorUpdateRequest, WorkExecutorUpdateResponse> getMapper() {
        return controllerMapper;
    }

    @Override
    public AdminService<WorkExecutorServiceModel, WorkExecutorServiceExtendedModel,
            WorkExecutorEntity, Long> getService() {
        return service;
    }

    @Override
    public AuditServiceMapper getAuditServiceMapper() {
        return auditServiceMapper;
    }
}

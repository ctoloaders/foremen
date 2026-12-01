package com.foremen.controller.model.mapper;

import com.foremen.config.mapper.ForemenMapperConfig;
import com.foremen.controller.model.*;
import com.foremen.mapper.ControllerToServiceMapper;
import com.foremen.service.model.WorkExecutorBankAccountModel;
import com.foremen.service.model.WorkExecutorServiceExtendedModel;
import com.foremen.service.model.WorkExecutorServiceModel;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(config = ForemenMapperConfig.class)
public interface WorkExecutorControllerMapper extends ControllerToServiceMapper<
        WorkExecutorServiceModel,
        WorkExecutorServiceExtendedModel,
        WorkExecutorDtoModel,
        WorkExecutorDtoExtendedModel,
        WorkExecutorCreateRequest,
        WorkExecutorCreateResponse,
        WorkExecutorUpdateRequest,
        WorkExecutorUpdateResponse> {

    @Override
    @Mapping(target = "id", ignore = true)
    WorkExecutorServiceExtendedModel toServiceExtendedModel(WorkExecutorCreateRequest source);

    @Override
    @Mapping(target = "id", ignore = true)
    WorkExecutorServiceExtendedModel toUpdateServiceExtendedModel(WorkExecutorUpdateRequest source);

    @Mapping(target = "id", ignore = true)
    WorkExecutorBankAccountModel toBankAccountModel(WorkExecutorBankAccountRequest source);
}

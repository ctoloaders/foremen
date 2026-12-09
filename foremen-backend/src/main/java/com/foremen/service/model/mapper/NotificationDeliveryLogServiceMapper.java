package com.foremen.service.model.mapper;

import java.util.Set;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

import com.foremen.config.mapper.ForemenMapperConfig;
import com.foremen.dao.model.NotificationDeliveryLogEntity;
import com.foremen.mapper.ServiceToDaoMapper;
import com.foremen.service.model.NotificationDeliveryLogServiceExtendedModel;
import com.foremen.service.model.NotificationDeliveryLogServiceModel;

/** FOR-05-07c: read-side mapping of the delivery log; the write-side methods are never used (read-only). */
@Mapper(config = ForemenMapperConfig.class)
public interface NotificationDeliveryLogServiceMapper extends
        ServiceToDaoMapper<NotificationDeliveryLogEntity, NotificationDeliveryLogServiceModel,
                NotificationDeliveryLogServiceExtendedModel> {

    @Override
    default Set<String> getI18nSupportedProperties() {
        return Set.of();
    }

    @Override
    NotificationDeliveryLogServiceModel toServiceModel(NotificationDeliveryLogEntity source);

    @Override
    NotificationDeliveryLogServiceExtendedModel toServiceExtendedModel(NotificationDeliveryLogEntity source);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "user", ignore = true)
    @Mapping(target = "notification", ignore = true)
    @Mapping(target = "providerMessageId", ignore = true)
    NotificationDeliveryLogEntity toCreateDaoModel(NotificationDeliveryLogServiceExtendedModel source);

    @Override
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "user", ignore = true)
    @Mapping(target = "notification", ignore = true)
    @Mapping(target = "providerMessageId", ignore = true)
    void updateFields(NotificationDeliveryLogServiceExtendedModel source,
            @MappingTarget NotificationDeliveryLogEntity target);
}

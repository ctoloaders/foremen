package com.foremen.service.model.mapper;

import com.foremen.config.mapper.ForemenMapperConfig;
import com.foremen.dao.model.WorkExecutorBankAccountEntity;
import com.foremen.dao.model.WorkExecutorEntity;
import com.foremen.mapper.ServiceToDaoMapper;
import com.foremen.service.NipValidator;
import com.foremen.service.model.WorkExecutorBankAccountModel;
import com.foremen.service.model.WorkExecutorServiceExtendedModel;
import com.foremen.service.model.WorkExecutorServiceModel;
import org.mapstruct.AfterMapping;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.MappingTarget;

import java.util.Set;

@Mapper(config = ForemenMapperConfig.class)
public interface WorkExecutorServiceMapper
        extends ServiceToDaoMapper<WorkExecutorEntity, WorkExecutorServiceModel, WorkExecutorServiceExtendedModel> {

    @Override
    default Set<String> getI18nSupportedProperties() {
        return Set.of();
    }

    @Override
    @Mapping(target = "id", ignore = true)
    WorkExecutorEntity toCreateDaoModel(WorkExecutorServiceExtendedModel source);

    @Override
    @Mapping(target = "id", ignore = true)
    void updateFields(WorkExecutorServiceExtendedModel source, @MappingTarget WorkExecutorEntity target);

    @Mapping(target = "id", ignore = true)
    WorkExecutorBankAccountEntity toBankAccountEntity(WorkExecutorBankAccountModel source);

    /** Stores the NIP as ten digits and bank account numbers without whitespace (R1.3). */
    @AfterMapping
    default void normalizeValues(@MappingTarget WorkExecutorEntity target) {
        if (target.getNip() != null && NipValidator.isValidNip(target.getNip())) {
            target.setNip(NipValidator.normalize(target.getNip()));
        }
        for (WorkExecutorBankAccountEntity account : target.getBankAccounts()) {
            account.setAccountNumber(stripWhitespace(account.getAccountNumber()));
        }
    }

    /** Named so MapStruct does not apply it to every String property (it stripped spaces from names). */
    @org.mapstruct.Named("stripWhitespace")
    static String stripWhitespace(String value) {
        return value == null ? null : value.replaceAll("\\s+", "");
    }
}

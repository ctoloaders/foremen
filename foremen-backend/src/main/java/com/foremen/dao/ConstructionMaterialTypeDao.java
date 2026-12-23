package com.foremen.dao;

import java.util.Optional;

import org.springframework.stereotype.Repository;

import com.foremen.dao.model.ConstructionMaterialTypeEntity;

@Repository
public interface ConstructionMaterialTypeDao extends AdminDao<ConstructionMaterialTypeEntity, Long> {

    /** FOR-05-16: the generic "package consumption" type. */
    Optional<ConstructionMaterialTypeEntity> findFirstByPackageConsumptionTrue();
}

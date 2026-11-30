package com.foremen.dao;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.AiFeatureConfigEntity;

@Repository
public interface AiFeatureConfigDao extends JpaRepository<AiFeatureConfigEntity, Long> {

    Optional<AiFeatureConfigEntity> findByCode(String code);
}

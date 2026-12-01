package com.foremen.dao;

import java.util.Optional;

import org.springframework.stereotype.Repository;

import com.foremen.dao.model.ClientProfileEntity;

/** DAO for {@link ClientProfileEntity} (FOR-05-14). */
@Repository
public interface ClientProfileDao extends AdminDao<ClientProfileEntity, Long> {

    Optional<ClientProfileEntity> findByUserId(Long userId);
}

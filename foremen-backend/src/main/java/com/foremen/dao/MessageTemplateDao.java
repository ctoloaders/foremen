package com.foremen.dao;

import java.util.Optional;

import org.springframework.stereotype.Repository;

import com.foremen.dao.model.MessageTemplateEntity;

/** FOR-05-07c (Requirement 16.1): notification text templates. */
@Repository
public interface MessageTemplateDao extends AdminDao<MessageTemplateEntity, Long> {

    Optional<MessageTemplateEntity> findByKey(String key);
}

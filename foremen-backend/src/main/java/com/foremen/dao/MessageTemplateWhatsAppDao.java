package com.foremen.dao;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.MessageTemplateWhatsAppEntity;
import com.foremen.service.notification.channel.WhatsAppTemplateStatus;

/** FOR-05-07c (Requirement 18.1): WhatsApp template versions. */
@Repository
public interface MessageTemplateWhatsAppDao extends JpaRepository<MessageTemplateWhatsAppEntity, Long> {

    List<MessageTemplateWhatsAppEntity> findByTemplateId(Long templateId);

    List<MessageTemplateWhatsAppEntity> findByStatus(WhatsAppTemplateStatus status);

    Optional<MessageTemplateWhatsAppEntity> findByTemplateIdAndLocaleAndTextHash(Long templateId, String locale, String textHash);

    Optional<MessageTemplateWhatsAppEntity> findFirstByTemplateIdAndLocaleOrderByVersionDesc(Long templateId, String locale);
}

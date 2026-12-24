package com.foremen.dao;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.DocumentContentCheckEntity;

/** FOR-05-08 Round 11 item 6: stored content checks. */
@Repository
public interface DocumentContentCheckDao extends JpaRepository<DocumentContentCheckEntity, Long> {

    List<DocumentContentCheckEntity> findByDocumentIdOrderByIdDesc(Long documentId);
}

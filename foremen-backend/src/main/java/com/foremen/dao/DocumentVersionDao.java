package com.foremen.dao;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.DocumentVersionEntity;

/** FOR-05-08 Round 11 item 5: the version chain of a document. */
@Repository
public interface DocumentVersionDao extends JpaRepository<DocumentVersionEntity, Long> {

    List<DocumentVersionEntity> findByDocumentIdOrderBySequenceAsc(Long documentId);

    Optional<DocumentVersionEntity> findFirstByDocumentIdOrderBySequenceDesc(Long documentId);
}

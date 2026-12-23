package com.foremen.dao;

import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.ClientProformaPurchaseEntity;

/** FOR-06-14 (R3.2, R3.4): source purchase lines of a Materials_Draft. */
@Repository
public interface ClientProformaPurchaseDao extends AdminDao<ClientProformaPurchaseEntity, Long> {

    /** Sources of one draft with the line and its document fetched, in insertion order. */
    @Query("SELECT s FROM ClientProformaPurchaseEntity s JOIN FETCH s.procurementLine l JOIN FETCH l.document "
            + "WHERE s.proforma.id = :proformaId ORDER BY s.id")
    List<ClientProformaPurchaseEntity> findByProformaIdWithLines(@Param("proformaId") Long proformaId);
}

package com.foremen.dao;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.ClientProformaCashPaymentEntity;

/** FOR-11-07 (R4.3, R13.2): cash payments of a client proforma. */
@Repository
public interface ClientProformaCashPaymentDao extends AdminDao<ClientProformaCashPaymentEntity, Long> {

    /** Σ of the non-void cash payments of a proforma; 0 when none. */
    @Query("SELECT COALESCE(SUM(c.amount), 0) FROM ClientProformaCashPaymentEntity c "
            + "WHERE c.proforma.id = :proformaId AND c.voided = false AND c.ledgerLinked = false")
    BigDecimal sumActiveByProformaId(@Param("proformaId") Long proformaId);

    @Query("SELECT c FROM ClientProformaCashPaymentEntity c WHERE c.proforma.id = :proformaId ORDER BY c.id")
    List<ClientProformaCashPaymentEntity> findByProformaId(@Param("proformaId") Long proformaId);
}

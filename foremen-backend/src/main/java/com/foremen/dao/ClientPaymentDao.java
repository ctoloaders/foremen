package com.foremen.dao;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.ClientPaymentEntity;

/** FOR-11-06 (R1.1): DAO of the unified client payment base row. */
@Repository
public interface ClientPaymentDao extends AdminDao<ClientPaymentEntity, Long> {

    /** The unified payment id of a materials proforma (the id the {@code /api/client-payments/{id}} paths take). */
    @Query("SELECT p.payment.id FROM ClientProformaEntity p WHERE p.id = :proformaId")
    Long findPaymentIdByProformaId(@Param("proformaId") Long proformaId);

    /** FOR-11-08 (R3.5): Σ {@code paidGross} of the project's payments of one kind (all gross). */
    @Query("SELECT COALESCE(SUM(p.paidGross), 0) FROM ClientPaymentEntity p "
            + "WHERE p.project.id = :projectId AND p.kind = :kind")
    java.math.BigDecimal sumPaidGross(@Param("projectId") Long projectId,
                                      @Param("kind") com.foremen.service.clientpayment.ClientPaymentKind kind);
}

package com.foremen.dao;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.ExternalOrderInstallmentEntity;

/** FOR-11-03 bug-report R6 #8: installment plan parts of external orders. */
@Repository
public interface ExternalOrderInstallmentDao extends AdminDao<ExternalOrderInstallmentEntity, Long> {

    @Query("SELECT i FROM ExternalOrderInstallmentEntity i WHERE i.externalOrder.id = :orderId ORDER BY i.seq")
    List<ExternalOrderInstallmentEntity> findByExternalOrderId(@Param("orderId") Long orderId);

    @Query("SELECT i FROM ExternalOrderInstallmentEntity i WHERE i.externalOrder.id IN :orderIds "
            + "ORDER BY i.externalOrder.id, i.seq")
    List<ExternalOrderInstallmentEntity> findByExternalOrderIds(@Param("orderIds") Collection<Long> orderIds);

    @Modifying
    @Query("DELETE FROM ExternalOrderInstallmentEntity i WHERE i.externalOrder.id = :orderId")
    int deleteByExternalOrderId(@Param("orderId") Long orderId);
}

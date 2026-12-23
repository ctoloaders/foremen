package com.foremen.dao;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.ClientProformaLinePurchaseEntity;

/** FOR-06-14 (R3.7): links of proforma rows to their source purchases. */
@Repository
public interface ClientProformaLinePurchaseDao
        extends CrudRepository<ClientProformaLinePurchaseEntity, ClientProformaLinePurchaseEntity.Key> {

    /** Removes every link of the rows of one proforma (before the rows are rebuilt). */
    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM ClientProformaLinePurchaseEntity l WHERE l.id.proformaLineId IN "
            + "(SELECT x.id FROM ClientProformaLineEntity x WHERE x.proforma.id = :proformaId)")
    int deleteByProformaId(@Param("proformaId") Long proformaId);
}

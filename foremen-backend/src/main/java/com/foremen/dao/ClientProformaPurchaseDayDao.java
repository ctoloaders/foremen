package com.foremen.dao;

import java.util.List;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.foremen.dao.model.ClientProformaPurchaseDayEntity;

/** FOR-06-14 (R3.4): edited Day_Mode prices of a Materials_Draft. */
@Repository
public interface ClientProformaPurchaseDayDao
        extends CrudRepository<ClientProformaPurchaseDayEntity, ClientProformaPurchaseDayEntity.Key> {

    @Query("SELECT d FROM ClientProformaPurchaseDayEntity d WHERE d.id.proformaId = :proformaId")
    List<ClientProformaPurchaseDayEntity> findByProformaId(@Param("proformaId") Long proformaId);
}

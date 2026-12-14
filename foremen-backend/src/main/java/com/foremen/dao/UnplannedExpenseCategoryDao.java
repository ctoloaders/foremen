package com.foremen.dao;

import java.util.Optional;

import com.foremen.dao.model.UnplannedExpenseCategoryEntity;
import org.springframework.stereotype.Repository;

@Repository
public interface UnplannedExpenseCategoryDao extends AdminDao<UnplannedExpenseCategoryEntity, Long> {

    /** FOR-05-04b (task 4.9): the category of a purchase sheet is resolved by its code. */
    Optional<UnplannedExpenseCategoryEntity> findByCode(String code);
}

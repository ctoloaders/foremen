package com.foremen.dao;

import com.foremen.dao.model.WorkExecutorEntity;
import org.springframework.stereotype.Repository;

@Repository
public interface WorkExecutorDao extends AdminDao<WorkExecutorEntity, Long> {
}

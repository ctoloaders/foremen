package com.foremen.dao;

import org.springframework.data.jpa.repository.JpaRepository;

import com.foremen.dao.model.PackageWorksDefaultsEntity;

public interface PackageWorksDefaultsDao extends JpaRepository<PackageWorksDefaultsEntity, Long> {
}

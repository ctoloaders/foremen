package com.foremen.dao;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.foremen.dao.model.PackageWorkVolumeEntity;

public interface PackageWorkVolumeDao extends JpaRepository<PackageWorkVolumeEntity, Long> {

    List<PackageWorkVolumeEntity> findByOfferPackageId(Long offerPackageId);
}

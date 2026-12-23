package com.foremen.dao.model;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * FOR-05-16 (R2.3, R3.4): the volume of a work inside a package. A row means the work is in the package.
 * Unique per {@code (offer_package_id, work_item_id)}.
 */
@Entity
@Table(name = "package_work_volumes")
@Getter
@Setter
@NoArgsConstructor
public class PackageWorkVolumeEntity extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "offer_package_id", nullable = false)
    private OfferPackageEntity offerPackage;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "work_item_id", nullable = false)
    private WorkItemEntity workItem;

    @Column(name = "volume", nullable = false, precision = 14, scale = 3)
    private BigDecimal volume;
}

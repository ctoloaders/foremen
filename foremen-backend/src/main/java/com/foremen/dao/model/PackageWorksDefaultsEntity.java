package com.foremen.dao.model;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** FOR-05-16 (R4.5): the single global-defaults row for package construction materials percent and design price. */
@Entity
@Table(name = "package_works_defaults")
@Getter
@Setter
@NoArgsConstructor
public class PackageWorksDefaultsEntity extends BaseEntity {

    @Column(name = "construction_materials_percent", nullable = false, precision = 6, scale = 2)
    private BigDecimal constructionMaterialsPercent = new BigDecimal("20");

    @Column(name = "design_price_per_m2", nullable = false, precision = 14, scale = 2)
    private BigDecimal designPricePerM2 = new BigDecimal("50");
}

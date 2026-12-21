package com.foremen.dao.model;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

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
 * FOR-11-08 (R3.4, R3.7): links a {@code PACKAGE} purchase position to paid works money
 * ({@code package_material_fundings}). At most one active (not reversed) funding per position. Not a
 * managed CRUD entity: it is read and written only through the package funding service.
 */
@Entity
@Table(name = "package_material_fundings")
@Getter
@Setter
@NoArgsConstructor
public class PackageMaterialFundingEntity extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "project_id", nullable = false)
    private ProjectEntity project;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "position_id", nullable = false)
    private PurchasePositionEntity position;

    /** Gross amount; updated to the actual purchase total when the position is ordered (R3.6). */
    @Column(name = "amount_gross", nullable = false, precision = 14, scale = 2)
    private BigDecimal amountGross;

    @Column(name = "reversed_at")
    private OffsetDateTime reversedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reversed_by_id")
    private UserEntity reversedBy;
}

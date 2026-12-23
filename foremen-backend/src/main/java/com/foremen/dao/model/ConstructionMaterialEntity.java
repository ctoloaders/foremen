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

@Entity
@Table(name = "construction_materials")
@Getter
@Setter
@NoArgsConstructor
public class ConstructionMaterialEntity extends BaseEntity {

    @Column(name = "name_ru", nullable = false)
    private String nameRU;

    @Column(name = "name_pl", nullable = false)
    private String namePL;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "type_id", nullable = false)
    private ConstructionMaterialTypeEntity type;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "producer_id")
    private MaterialProducerEntity producer;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "seller_id")
    private MaterialSellerEntity seller;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "unit_id", nullable = false)
    private MeasurementUnitEntity unit;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "currency_id", nullable = false)
    private CurrencyEntity currency;

    @Column(name = "purchase_price", precision = 12, scale = 2)
    private BigDecimal purchasePrice;

    @Column(name = "retail_gross", precision = 12, scale = 2)
    private BigDecimal retailGross;

    @Column(name = "retail_net", precision = 12, scale = 2)
    private BigDecimal retailNet;

    /**
     * Materialized self-cost (себестоимость), net. Seeded once as {@code retailNet − 10%} by the
     * back-fill migration, then edited independently through the material admin CRUD. It is NOT
     * recomputed from {@code retailNet} on update.
     */
    @Column(name = "cost_net", nullable = false, precision = 12, scale = 2)
    private BigDecimal costNet = BigDecimal.ZERO;

    /**
     * {@code costNet} is optional on create (the request field is nullable) but the column is NOT NULL: the
     * request mapper assigns {@code null} when it is omitted, which used to surface as a 409 data-integrity
     * error. Default to zero on insert only; an update never changes a supplied value.
     */
    @jakarta.persistence.PrePersist
    void defaultCostNetOnInsert() {
        if (costNet == null) {
            costNet = BigDecimal.ZERO;
        }
    }

    @Column(name = "website", length = 255)
    private String website;

    /** GCS object key (NOT the CDN URL); resolved to a CDN URL only on the DTO. */
    @Column(name = "image", length = 512)
    private String image;

    @Column(nullable = false)
    private boolean active = true;

    /** FOR-05-16: marks the generic "package consumption" material. */
    @Column(name = "package_consumption", nullable = false)
    private boolean packageConsumption = false;
}

package com.foremen.dao.model;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "finishing_materials")
@Getter
@Setter
@NoArgsConstructor
public class FinishingMaterialEntity extends BaseEntity implements com.foremen.service.gdriveimport.section.ImportTagged {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id", nullable = false)
    private MaterialCategoryEntity category;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "material_id", nullable = false)
    private MaterialEntity material;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "type_id")
    private MaterialTypeEntity type;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "producer_id")
    private MaterialProducerEntity producer;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
            name = "finishing_material_packages",
            joinColumns = @JoinColumn(name = "finishing_material_id"),
            inverseJoinColumns = @JoinColumn(name = "offer_package_id"))
    private Set<OfferPackageEntity> packages = new HashSet<>();

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "unit_id", nullable = false)
    private MeasurementUnitEntity unit;

    /**
     * Owning project (FOR-11-00 R2.2). {@code null} = Global_Material (shared catalog); set =
     * Project_Material, hidden from the global {@code /api/finishing-materials} list.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "project_id")
    private ProjectEntity project;

    /** Optional seller of the material (FOR-11-00 R2.2); nullable, ON DELETE SET NULL. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "seller_id")
    private MaterialSellerEntity seller;

    @Column(name = "model", length = 255)
    private String model;

    @Column(name = "sku", length = 255)
    private String sku;

    @Column(name = "features", columnDefinition = "text")
    private String features;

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

    /** Package size used by the estimate. Required by the table; new rows start at 1. */
    @Column(name = "package_volume", nullable = false, precision = 12, scale = 4)
    private BigDecimal packageVolume = BigDecimal.ONE;

    @Column(name = "link", length = 1024)
    private String link;

    /** GCS object key (NOT the CDN URL); resolved to a CDN URL only on the DTO. */
    @Column(name = "photo", length = 512)
    private String photo;

    @Column(nullable = false)
    private boolean active = true;

    /** FOR-05-04c (design A9): the gdrive import job that created this record; plain id, no FK. */
    @jakarta.persistence.Column(name = "import_job_id", updatable = false)
    private Long importJobId;

    /** FOR-05-04c (design A9): the import section code that created this record. */
    @jakarta.persistence.Column(name = "import_section_code", length = 40, updatable = false)
    private String importSectionCode;
}

package com.foremen.dao.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Stored override for one AI feature. A null model or instruction means "use the code default".
 * The feature itself is registered in {@code AiFeatureCatalog}; this row only keeps the admin's choice.
 */
@Entity
@Table(name = "ai_feature_configs")
@Getter
@Setter
@NoArgsConstructor
public class AiFeatureConfigEntity extends BaseEntity {

    @Column(nullable = false, unique = true, length = 64)
    private String code;

    @Column(length = 128)
    private String model;

    @Column(columnDefinition = "TEXT")
    private String instruction;
}

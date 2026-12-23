package com.foremen.dao.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "construction_material_types")
@Getter
@Setter
@NoArgsConstructor
public class ConstructionMaterialTypeEntity extends BaseEntity {

    @Column(nullable = false, unique = true)
    private String code;

    @Column(name = "name_ru", nullable = false)
    private String nameRU;

    @Column(name = "name_pl", nullable = false)
    private String namePL;

    @Column(nullable = false)
    private boolean active = true;

    /** FOR-05-16: marks the generic "package consumption" type. */
    @Column(name = "package_consumption", nullable = false)
    private boolean packageConsumption = false;
}

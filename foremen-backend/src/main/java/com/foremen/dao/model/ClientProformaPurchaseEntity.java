package com.foremen.dao.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

/**
 * FOR-06-14 (R3.2, R3.7): a source purchase line of a Materials_Draft
 * ({@code client_proforma_purchases}, changeset 436). The unique line key blocks a line in two proformas;
 * the override is the edited Line_Mode gross price.
 */
@Entity
@Table(name = "client_proforma_purchases")
@Getter
@Setter
@NoArgsConstructor
public class ClientProformaPurchaseEntity extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "proforma_id", nullable = false, updatable = false)
    private ClientProformaEntity proforma;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "procurement_line_id", nullable = false, updatable = false)
    private ProcurementLineEntity procurementLine;

    @Column(name = "client_gross_override", precision = 14, scale = 2)
    private BigDecimal clientGrossOverride;
}

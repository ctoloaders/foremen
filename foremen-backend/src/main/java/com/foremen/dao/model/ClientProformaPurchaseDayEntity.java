package com.foremen.dao.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * FOR-06-14 (R3.4): an edited Day_Mode price of a Materials_Draft
 * ({@code client_proforma_purchase_days}, changeset 437), keyed by {@code (proforma_id, purchase_day)}.
 */
@Entity
@Table(name = "client_proforma_purchase_days")
@Getter
@Setter
@NoArgsConstructor
public class ClientProformaPurchaseDayEntity {

    @EmbeddedId
    private Key id;

    @MapsId("proformaId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "proforma_id", nullable = false)
    private ClientProformaEntity proforma;

    @Column(name = "client_gross_override", nullable = false, precision = 14, scale = 2)
    private BigDecimal clientGrossOverride;

    public ClientProformaPurchaseDayEntity(ClientProformaEntity proforma, LocalDate day, BigDecimal clientGrossOverride) {
        this.id = new Key(proforma.getId(), day);
        this.proforma = proforma;
        this.clientGrossOverride = clientGrossOverride;
    }

    public LocalDate getPurchaseDay() {
        return id.getPurchaseDay();
    }

    @Embeddable
    @Getter
    @Setter
    @NoArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {

        @Column(name = "proforma_id")
        private Long proformaId;

        @Column(name = "purchase_day")
        private LocalDate purchaseDay;

        public Key(Long proformaId, LocalDate purchaseDay) {
            this.proformaId = proformaId;
            this.purchaseDay = purchaseDay;
        }
    }
}

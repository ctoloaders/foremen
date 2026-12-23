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

/**
 * FOR-06-14 (R3.7, R3.8): link of a proforma row to a source purchase
 * ({@code client_proforma_line_purchases}, changeset 438). One source in Line_Mode, all sources of the day
 * in Day_Mode. Rebuilt together with the rows.
 */
@Entity
@Table(name = "client_proforma_line_purchases")
@Getter
@Setter
@NoArgsConstructor
public class ClientProformaLinePurchaseEntity {

    @EmbeddedId
    private Key id;

    @MapsId("proformaLineId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "proforma_line_id", nullable = false)
    private ClientProformaLineEntity proformaLine;

    @MapsId("proformaPurchaseId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "proforma_purchase_id", nullable = false)
    private ClientProformaPurchaseEntity proformaPurchase;

    public ClientProformaLinePurchaseEntity(ClientProformaLineEntity line, ClientProformaPurchaseEntity purchase) {
        this.id = new Key(line.getId(), purchase.getId());
        this.proformaLine = line;
        this.proformaPurchase = purchase;
    }

    @Embeddable
    @Getter
    @Setter
    @NoArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {

        @Column(name = "proforma_line_id")
        private Long proformaLineId;

        @Column(name = "proforma_purchase_id")
        private Long proformaPurchaseId;

        public Key(Long proformaLineId, Long proformaPurchaseId) {
            this.proformaLineId = proformaLineId;
            this.proformaPurchaseId = proformaPurchaseId;
        }
    }
}

package com.foremen.dao.model;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * FOR-05-14 R1.1: legal entity that performs the works and is a party to the contract. Single-value
 * legal data, not translated. Not project-scoped.
 */
@Entity
@Table(name = "work_executors")
@Getter
@Setter
@NoArgsConstructor
public class WorkExecutorEntity extends BaseEntity {

    @Column(name = "legal_name", nullable = false)
    private String legalName;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    /** Normalized ten-digit NIP. */
    @Column(nullable = false, length = 10)
    private String nip;

    @Column(length = 500)
    private String address;

    @Column(name = "google_place_id", length = 255)
    private String googlePlaceId;

    @Column(name = "formatted_address", length = 500)
    private String formattedAddress;

    @Column(name = "latitude", precision = 10, scale = 7)
    private java.math.BigDecimal latitude;

    @Column(name = "longitude", precision = 10, scale = 7)
    private java.math.BigDecimal longitude;

    @Column(length = 14)
    private String regon;

    @Column(length = 255)
    private String email;

    @Column(name = "representative_name", length = 255)
    private String representativeName;

    @Column(name = "representative_role", length = 255)
    private String representativeRole;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "executor_id", nullable = false)
    @OrderBy("id")
    private List<WorkExecutorBankAccountEntity> bankAccounts = new ArrayList<>();
}

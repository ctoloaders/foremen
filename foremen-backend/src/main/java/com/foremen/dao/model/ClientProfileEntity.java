package com.foremen.dao.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * FOR-05-14 (R2.1, R2.2): legal and contact data of one CLIENT user, used to prefill contract
 * documents. Maps {@code client_profiles} (changeset 320). One row per user. The data is single-value
 * legal data and is not translated.
 */
@Entity
@Table(name = "client_profiles")
@Getter
@Setter
@NoArgsConstructor
public class ClientProfileEntity extends BaseEntity {

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private UserEntity user;

    @Enumerated(EnumType.STRING)
    @Column(name = "client_type", nullable = false, length = 16)
    private ClientType clientType = ClientType.PERSON;

    /** Full name of the person or the company name. */
    @Column(name = "name", length = 255)
    private String name;

    /** Tax id, company only; 10 digits. */
    @Column(name = "nip", length = 10)
    private String nip;

    @Column(name = "address", length = 512)
    private String address;

    @Column(name = "google_place_id", length = 255)
    private String googlePlaceId;

    @Column(name = "formatted_address", length = 500)
    private String formattedAddress;

    @Column(name = "latitude", precision = 10, scale = 7)
    private java.math.BigDecimal latitude;

    @Column(name = "longitude", precision = 10, scale = 7)
    private java.math.BigDecimal longitude;

    @Column(name = "pesel", length = 32)
    private String pesel;

    @Column(name = "id_document", length = 128)
    private String idDocument;

    @Column(name = "phone", length = 64)
    private String phone;

    /** E-mail used in documents; may differ from the login e-mail. */
    @Column(name = "document_email", length = 255)
    private String documentEmail;
}

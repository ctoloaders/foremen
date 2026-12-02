package com.foremen.service.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class WorkExecutorServiceModel {
    private Long id;
    private String legalName;
    private String displayName;
    private String nip;
    private String address;
    private String googlePlaceId;
    private String formattedAddress;
    private java.math.BigDecimal latitude;
    private java.math.BigDecimal longitude;
    private String regon;
    private String email;
    private String representativeName;
    private String representativeRole;
}

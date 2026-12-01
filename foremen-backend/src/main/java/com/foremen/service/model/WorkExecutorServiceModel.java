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
}

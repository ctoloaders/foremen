package com.foremen.controller.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record LoginMethodRequest(
    @NotBlank @Email String email
) {}

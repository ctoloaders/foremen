package com.foremen.controller.dto.auth;

/** {@code method} is {@code OTP} for a client account and {@code PASSWORD} otherwise. */
public record LoginMethodResponse(String method) {}

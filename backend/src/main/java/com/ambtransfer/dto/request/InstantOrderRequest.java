package com.ambtransfer.dto.request;

import jakarta.validation.constraints.*;

public record InstantOrderRequest(
    @NotBlank @Size(max=50) String userName,
    @NotBlank @Pattern(regexp="[0-9+() -]{5,30}") String userPhone,
    @NotBlank @Size(max=255) String originAddress,
    @NotBlank @Size(max=255) String destAddress,
    @NotNull @Pattern(regexp="BASIC|MONITORING") String serviceLevel,
    @Size(max=1000) String patientNote,
    @NotNull @DecimalMin("-90") @DecimalMax("90") Double originLat,
    @NotNull @DecimalMin("-180") @DecimalMax("180") Double originLng,
    @NotNull @DecimalMin("-90") @DecimalMax("90") Double destLat,
    @NotNull @DecimalMin("-180") @DecimalMax("180") Double destLng) {}

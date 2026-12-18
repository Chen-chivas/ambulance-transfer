package com.ambtransfer.dto.request;

import jakarta.validation.constraints.*;
import java.time.Instant;

/** Coordinates are always WGS84 (GPS / browser geolocation). Speed is metres/second. */
public record LocationRequest(
    @NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
    @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude,
    @PositiveOrZero @DecimalMax("10000") Double accuracy,
    @PositiveOrZero @DecimalMax("150") Double speed,
    @DecimalMin("0") @DecimalMax(value="360", inclusive=false) Double heading,
    @NotNull Instant recordedAt) {}

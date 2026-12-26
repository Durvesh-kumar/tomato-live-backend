package com.tomatolive.modules.dispatch.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

/**
 * Payload for high-frequency rider GPS location pings.
 */
@Schema(description = "Current GPS coordinates of a rider.")
public record RiderLocationUpdateRequest(
        @NotNull(message = "Latitude is required")
        @DecimalMin(value = "-90.0", message = "Latitude must be >= -90")
        @DecimalMax(value = "90.0", message = "Latitude must be <= 90")
        @Schema(description = "Rider latitude coordinate.", example = "28.5355")
        Double lat,

        @NotNull(message = "Longitude is required")
        @DecimalMin(value = "-180.0", message = "Longitude must be >= -180")
        @DecimalMax(value = "180.0", message = "Longitude must be <= 180")
        @Schema(description = "Rider longitude coordinate.", example = "77.3910")
        Double lng
) {}
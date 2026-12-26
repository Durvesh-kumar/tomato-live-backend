package com.tomatolive.modules.eval.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class EvalActorsRequest {

    @Min(0)
    private int riders;

    @Min(0)
    private int restaurants;

    @Min(0)
    private int customers;

    @NotNull(message = "near location is required")
    @Valid
    private LocationDto near;

    @JsonProperty("rider_capacity")
    @Min(1)
    @Builder.Default
    private Integer riderCapacity = 2;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class LocationDto {
        private double lat;
        private double lng;
    }
}
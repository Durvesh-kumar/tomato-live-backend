package com.tomatolive.modules.location.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * Response returned after updating or fetching the last known rider location.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LocationResponse {

    @JsonProperty("order_id")
    private UUID orderId;

    @JsonProperty("rider_id")
    private UUID riderId;

    private double lat;
    private double lng;

    @JsonProperty("updated_at")
    private Instant updatedAt;

    public static LocationResponse fromEvent(LocationUpdateEvent event) {
        return LocationResponse.builder()
                .orderId(event.getOrderId())
                .riderId(event.getRiderId())
                .lat(event.getLat())
                .lng(event.getLng())
                .updatedAt(event.getUpdatedAt())
                .build();
    }
}
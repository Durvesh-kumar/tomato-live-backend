package com.tomatolive.modules.location.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * Event payload cached in Redis, published to Kafka, and streamed over SSE.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LocationUpdateEvent {

    @JsonProperty("order_id")
    private UUID orderId;

    @JsonProperty("rider_id")
    private UUID riderId;

    private double lat;
    private double lng;

    @JsonProperty("updated_at")
    private Instant updatedAt;
}
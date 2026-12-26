package com.tomatolive.modules.rider.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

/**
 * Response payload returned after a rider accepts a delivery offer.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AcceptOfferResponse {

    /**
     * Indicates whether the offer acceptance succeeded.
     */
    private boolean accepted;

    /**
     * Unique identifier of the accepted offer (serialized as "offer_id").
     */
    @JsonProperty("offer_id")
    private UUID offerId;

    /**
     * Unique identifier of the assigned order (serialized as "order_id").
     */
    @JsonProperty("order_id")
    private UUID orderId;

    /**
     * Unique identifier of the rider who accepted the offer (serialized as "rider_id").
     */
    @JsonProperty("rider_id")
    private UUID riderId;

    /**
     * Timestamp when the offer was accepted.
     */
    @JsonProperty("accepted_at")
    private Instant acceptedAt;
}
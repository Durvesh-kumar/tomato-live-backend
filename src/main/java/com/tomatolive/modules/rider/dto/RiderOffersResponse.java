package com.tomatolive.modules.rider.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.*;

import java.util.List;
import java.util.UUID;

/**
 * Contract response payload for {@code GET /api/riders/{id}/offers}.
 * Serializes to {@code {"offers": [{"offer_id": "...", "order_id": "..."}]}}.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RiderOffersResponse {

    /**
     * List of active (pending and non-expired) delivery offers for the rider.
     */
    private List<RiderOfferItem> offers;

    /**
     * Lightweight representation of a single offer item matching the automated test contract.
     */
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RiderOfferItem {

        /**
         * Unique identifier of the offer (serialized as "offer_id").
         */
        @JsonProperty("offer_id")
        private UUID offerId;

        /**
         * Unique identifier of the associated order (serialized as "order_id").
         */
        @JsonProperty("order_id")
        private UUID orderId;
    }
}
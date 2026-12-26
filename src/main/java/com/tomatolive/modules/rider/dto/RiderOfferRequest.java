package com.tomatolive.modules.rider.dto;

import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

/**
 * Request payload for creating and dispatching a new delivery offer to a rider.
 */
@Builder
public record RiderOfferRequest(
        /**
         * Unique identifier of the order being offered for delivery.
         */
        @NotNull(message = "orderId is required")
        UUID orderId,

        /**
         * Unique identifier of the target rider receiving this offer.
         */
        @NotNull(message = "riderId is required")
        UUID riderId,

        /**
         * Optional expiration timestamp for the offer.
         * Defaults to 30 seconds from creation time via @PrePersist if not provided.
         */
        Instant expiresAt
) { }
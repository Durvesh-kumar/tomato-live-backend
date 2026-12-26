package com.tomatolive.modules.dispatch.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;

/**
 * Confirmation payload returned after a rider atomically accepts an order offer.
 */
@Schema(description = "Confirmation returned when a rider successfully accepts a dispatch offer.")
public record AcceptOfferResponse(
        @Schema(description = "Accepted offer identifier.", example = "b6d9f1a2-3c4e-4b5a-8c9d-123456789abc")
        UUID offerId,

        @Schema(description = "Assigned order identifier.", example = "430b45cc-c306-4b23-ad1d-359860512345")
        UUID orderId,

        @Schema(description = "Rider identifier who won the assignment.", example = "7d6415a2-f249-434a-902a-10e998ea91d5")
        UUID riderId,

        @Schema(description = "Updated offer status.", example = "ACCEPTED")
        String status,

        @Schema(description = "Timestamp when the order was assigned.", example = "2026-12-24T20:15:30Z")
        Instant assignedAt
) {}
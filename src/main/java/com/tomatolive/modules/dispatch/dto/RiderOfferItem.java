package com.tomatolive.modules.dispatch.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

/**
 * Single dispatch offer entry returned in the rider offers list.
 * Field names match the required evaluation contract (offer_id, order_id).
 */
@Schema(description = "A pending dispatch offer assigned to a rider.")
public record RiderOfferItem(
        @JsonProperty("offer_id")
        @Schema(description = "Unique identifier of the dispatch offer.", example = "b6d9f1a2-3c4e-4b5a-8c9d-123456789abc")
        UUID offerId,

        @JsonProperty("order_id")
        @Schema(description = "Unique identifier of the ready order.", example = "430b45cc-c306-4b23-ad1d-359860512345")
        UUID orderId
) {}
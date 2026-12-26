package com.tomatolive.modules.dispatch.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/**
 * Wrapper response matching GET /api/riders/{id}/offers contract:
 * { "offers": [ { "offer_id": "...", "order_id": "..." } ] }
 */
@Schema(description = "List of active pending dispatch offers for a rider.")
public record RiderOffersResponse(
        @Schema(description = "Array of pending offers awaiting acceptance within the 30-second window.")
        List<RiderOfferItem> offers
) {}
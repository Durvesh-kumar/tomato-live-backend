package com.tomatolive.modules.dispatch.kafka;

import java.time.Instant;
import java.util.UUID;

/**
 * Kafka event published whenever an order transitions to the READY state,
 * decoupling dispatch matching from the HTTP request thread.
 */
public record OrderReadyEvent(
        UUID orderId,
        double restaurantLat,
        double restaurantLng,
        Instant readyAt
) {}
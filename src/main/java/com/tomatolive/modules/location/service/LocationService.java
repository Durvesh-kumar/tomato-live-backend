package com.tomatolive.modules.location.service;

import com.tomatolive.modules.location.dto.LocationResponse;
import com.tomatolive.modules.location.dto.LocationUpdateRequest;

import java.util.UUID;

/**
 * Handles rider location updates, Redis caching, Kafka publishing, and SSE stream lifecycle.
 */
public interface LocationService {

    LocationResponse updateRiderLocation(UUID riderId, LocationUpdateRequest request);

    LocationResponse getLastKnownLocation(UUID orderId);

    void completeOrderTracking(UUID orderId);
}
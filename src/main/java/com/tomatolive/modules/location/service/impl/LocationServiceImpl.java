package com.tomatolive.modules.location.service.impl;

import com.tomatolive.common.exception.ResourceNotFoundException;
import com.tomatolive.modules.location.dto.LocationResponse;
import com.tomatolive.modules.location.dto.LocationUpdateEvent;
import com.tomatolive.modules.location.dto.LocationUpdateRequest;
import com.tomatolive.modules.location.kafka.LocationEventProducer;
import com.tomatolive.modules.location.service.LocationService;
import com.tomatolive.modules.location.service.LocationSseService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

/**
 * Coordinates low-latency location caching in Redis and asynchronous SSE broadcasting via Kafka.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LocationServiceImpl implements LocationService {

    private final LocationSseService locationSseService;
    private final LocationEventProducer locationEventProducer;

    @Override
    public LocationResponse updateRiderLocation(UUID riderId, LocationUpdateRequest request) {
        LocationUpdateEvent event = LocationUpdateEvent.builder()
                .orderId(request.orderId())
                .riderId(riderId)
                .lat(request.lat())
                .lng(request.lng())
                .updatedAt(Instant.now())
                .build();

        // 1. Update Redis cache immediately so new SSE subscribers get the latest coordinates
        locationSseService.cacheLocation(request.orderId(), event);

        // 2. Publish to Kafka (LocationEventConsumer will fan-out to live SSE emitters)
        locationEventProducer.publishLocationUpdate(event);

        log.debug("Location updated for rider {} on order {}: ({}, {})",
                riderId, request.orderId(), request.lat(), request.lng());

        return LocationResponse.fromEvent(event);
    }

    @Override
    public LocationResponse getLastKnownLocation(UUID orderId) {
        LocationUpdateEvent lastLocation = locationSseService.getLastKnownLocation(orderId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "No live location found for order: " + orderId));

        return LocationResponse.fromEvent(lastLocation);
    }

    @Override
    public void completeOrderTracking(UUID orderId) {
        locationSseService.completeOrderTracking(orderId);
        log.info("Tracking completed and cache evicted for order {}", orderId);
    }
}
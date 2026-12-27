package com.tomatolive.modules.location.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.modules.location.dto.LocationUpdateEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Manages active SSE connections per order, caches the latest rider location
 * via Spring CacheManager (backed by Redis), and publishes updates to Kafka.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LocationSseService {

    public static final String CACHE_NAME = "order:location";
    public static final String TOPIC_LOCATION_UPDATES = "rider-location-updates";
    private static final long SSE_TIMEOUT_MS = 30 * 60 * 1000L; // 30 minutes

    private final CacheManager cacheManager;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    private final Map<UUID, List<SseEmitter>> emittersByOrder = new ConcurrentHashMap<>();

    /**
     * Registers a new SSE subscriber for the given order and immediately replays
     * the last cached location from Redis (if available).
     */
    public SseEmitter subscribe(UUID orderId) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        emittersByOrder.computeIfAbsent(orderId, k -> new CopyOnWriteArrayList<>()).add(emitter);

        emitter.onCompletion(() -> removeEmitter(orderId, emitter));
        emitter.onTimeout(() -> removeEmitter(orderId, emitter));
        emitter.onError(e -> removeEmitter(orderId, emitter));

        try {
            emitter.send(SseEmitter.event()
                    .name("connected")
                    .reconnectTime(3000L)
                    .data("Tracking stream opened for order: " + orderId));

            // Immediately replay the last cached location from CacheManager
            getLastKnownLocation(orderId).ifPresent(lastLocation -> {
                try {
                    emitter.send(SseEmitter.event()
                            .name("location-update")
                            .data(lastLocation));
                } catch (IOException e) {
                    log.debug("Failed to send cached location for order {}: {}", orderId, e.getMessage());
                    removeEmitter(orderId, emitter);
                    emitter.completeWithError(e);
                }
            });
        } catch (IOException e) {
            removeEmitter(orderId, emitter);
            emitter.completeWithError(e);
        }

        return emitter;
    }

    /**
     * Caches the latest location in Redis (via CacheManager) and publishes
     * the event to Kafka so LocationEventConsumer can broadcast it to SSE clients.
     */
    public void cacheAndPublishLocation(UUID orderId, LocationUpdateEvent event) {
        cacheLocation(orderId, event);
        publishToKafka(orderId, event);
    }

    /**
     * Stores the latest rider location in Redis using Spring CacheManager.
     */
    public void cacheLocation(UUID orderId, LocationUpdateEvent event) {
        Cache cache = cacheManager.getCache(CACHE_NAME);
        if (cache == null) {
            log.warn("Cache '{}' not configured in CacheManager", CACHE_NAME);
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(event);
            cache.put(orderId.toString(), json);
        } catch (JsonProcessingException e) {
            log.warn("Failed to serialize location for cache (order {}): {}", orderId, e.getMessage());
        }
    }

    /**
     * Publishes the location update event to Kafka.
     */
    public void publishToKafka(UUID orderId, LocationUpdateEvent event) {
        try {
            String payload = objectMapper.writeValueAsString(event);
            kafkaTemplate.send(TOPIC_LOCATION_UPDATES, orderId.toString(), payload);
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize location event for Kafka (order {}): {}", orderId, e.getMessage());
        }
    }

    /**
     * Broadcasts a rider location update to all active SSE clients tracking the order.
     * Called by LocationEventConsumer after reading from Kafka.
     */
    public void sendLocationUpdate(UUID orderId, LocationUpdateEvent event) {
        List<SseEmitter> emitters = emittersByOrder.get(orderId);
        if (emitters == null || emitters.isEmpty()) {
            return;
        }

        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                        .name("location-update")
                        .data(event));
            } catch (IOException e) {
                log.debug("Removing dead SSE emitter for order {}: {}", orderId, e.getMessage());
                removeEmitter(orderId, emitter);
            }
        }
    }

    /**
     * Reads the last cached location for an order from Redis via CacheManager.
     */
    public Optional<LocationUpdateEvent> getLastKnownLocation(UUID orderId) {
        Cache cache = cacheManager.getCache(CACHE_NAME);
        if (cache == null) {
            return Optional.empty();
        }

        String json = cache.get(orderId.toString(), String.class);
        if (json == null || json.isBlank()) {
            return Optional.empty();
        }

        try {
            return Optional.of(objectMapper.readValue(json, LocationUpdateEvent.class));
        } catch (JsonProcessingException e) {
            log.warn("Failed to deserialize cached location for order {}: {}", orderId, e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Closes all active SSE streams and evicts the cached location from Redis
     * (call when the order is DELIVERED or CANCELLED).
     */
    public void completeOrderTracking(UUID orderId) {
        Cache cache = cacheManager.getCache(CACHE_NAME);
        if (cache != null) {
            cache.evict(orderId.toString());
        }

        List<SseEmitter> emitters = emittersByOrder.remove(orderId);
        if (emitters != null) {
            emitters.forEach(SseEmitter::complete);
        }
    }

    private void removeEmitter(UUID orderId, SseEmitter emitter) {
        List<SseEmitter> emitters = emittersByOrder.get(orderId);
        if (emitters != null) {
            emitters.remove(emitter);
            if (emitters.isEmpty()) {
                emittersByOrder.remove(orderId);
            }
        }
    }
}
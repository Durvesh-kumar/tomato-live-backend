package com.tomatolive.modules.location.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tomatolive.modules.location.dto.LocationUpdateEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LocationSseServiceTest {

    @Mock
    private CacheManager cacheManager;

    @Mock
    private Cache cache;

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    private LocationSseService locationSseService;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        locationSseService = new LocationSseService(cacheManager, kafkaTemplate, objectMapper);
    }

    @Test
    void cacheLocation_shouldPutSerializedEventInRedisCache() {
        UUID orderId = UUID.randomUUID();
        LocationUpdateEvent event = LocationUpdateEvent.builder()
                .orderId(orderId)
                .riderId(UUID.randomUUID())
                .lat(28.5355)
                .lng(77.3910)
                .updatedAt(Instant.now())
                .build();

        when(cacheManager.getCache(LocationSseService.CACHE_NAME)).thenReturn(cache);

        locationSseService.cacheLocation(orderId, event);

        verify(cache, times(1)).put(eq(orderId.toString()), contains("28.5355"));
    }

    @Test
    void publishToKafka_shouldSendEventToLocationTopic() {
        UUID orderId = UUID.randomUUID();
        LocationUpdateEvent event = LocationUpdateEvent.builder()
                .orderId(orderId)
                .riderId(UUID.randomUUID())
                .lat(28.5355)
                .lng(77.3910)
                .updatedAt(Instant.now())
                .build();

        locationSseService.publishToKafka(orderId, event);

        verify(kafkaTemplate, times(1)).send(
                eq(LocationSseService.TOPIC_LOCATION_UPDATES),
                eq(orderId.toString()),
                contains("77.391")
        );
    }

    @Test
    void subscribe_shouldReturnEmitterWithoutError() {
        UUID orderId = UUID.randomUUID();
        when(cacheManager.getCache(LocationSseService.CACHE_NAME)).thenReturn(cache);
        when(cache.get(orderId.toString(), String.class)).thenReturn(null);

        SseEmitter emitter = locationSseService.subscribe(orderId);

        assertNotNull(emitter);
    }

    @Test
    void getLastKnownLocation_whenCacheEmpty_shouldReturnEmptyOptional() {
        UUID orderId = UUID.randomUUID();
        when(cacheManager.getCache(LocationSseService.CACHE_NAME)).thenReturn(cache);
        when(cache.get(orderId.toString(), String.class)).thenReturn(null);

        Optional<LocationUpdateEvent> result = locationSseService.getLastKnownLocation(orderId);

        assertTrue(result.isEmpty());
    }

    @Test
    void completeOrderTracking_shouldEvictCache() {
        UUID orderId = UUID.randomUUID();
        when(cacheManager.getCache(LocationSseService.CACHE_NAME)).thenReturn(cache);

        locationSseService.completeOrderTracking(orderId);

        verify(cache, times(1)).evict(orderId.toString());
    }
}
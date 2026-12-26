package com.tomatolive.modules.location.service;


import com.tomatolive.common.exception.ResourceNotFoundException;
import com.tomatolive.modules.location.dto.LocationResponse;
import com.tomatolive.modules.location.dto.LocationUpdateEvent;
import com.tomatolive.modules.location.dto.LocationUpdateRequest;
import com.tomatolive.modules.location.kafka.LocationEventProducer;
import com.tomatolive.modules.location.service.impl.LocationServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class LocationServiceImplTest {

    @Mock
    private LocationSseService locationSseService;

    @Mock
    private LocationEventProducer locationEventProducer;

    @InjectMocks
    private LocationServiceImpl locationService;

    @Test
    void updateRiderLocation_shouldCacheAndPublishToKafka() {
        UUID orderId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();

        LocationUpdateRequest request = LocationUpdateRequest.builder()
                .orderId(orderId)
                .lat(28.5355)
                .lng(77.3910)
                .build();

        LocationResponse response = locationService.updateRiderLocation(riderId, request);

        assertEquals(orderId, response.getOrderId());
        assertEquals(riderId, response.getRiderId());
        assertEquals(28.5355, response.getLat());
        assertEquals(77.3910, response.getLng());
        assertNotNull(response.getUpdatedAt());

        verify(locationSseService, times(1)).cacheLocation(eq(orderId), any(LocationUpdateEvent.class));
        verify(locationEventProducer, times(1)).publishLocationUpdate(any(LocationUpdateEvent.class));
    }

    @Test
    void getLastKnownLocation_whenExistsInCache_shouldReturnLocation() {
        UUID orderId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();

        LocationUpdateEvent cachedEvent = LocationUpdateEvent.builder()
                .orderId(orderId)
                .riderId(riderId)
                .lat(28.5355)
                .lng(77.3910)
                .updatedAt(Instant.now())
                .build();

        when(locationSseService.getLastKnownLocation(orderId)).thenReturn(Optional.of(cachedEvent));

        LocationResponse response = locationService.getLastKnownLocation(orderId);

        assertEquals(orderId, response.getOrderId());
        assertEquals(28.5355, response.getLat());
        assertEquals(77.3910, response.getLng());
    }

    @Test
    void getLastKnownLocation_whenCacheEmpty_shouldThrowNotFound() {
        UUID orderId = UUID.randomUUID();
        when(locationSseService.getLastKnownLocation(orderId)).thenReturn(Optional.empty());

        assertThrows(ResourceNotFoundException.class,
                () -> locationService.getLastKnownLocation(orderId));
    }

    @Test
    void completeOrderTracking_shouldDelegateToSseService() {
        UUID orderId = UUID.randomUUID();

        locationService.completeOrderTracking(orderId);

        verify(locationSseService, times(1)).completeOrderTracking(orderId);
    }
}
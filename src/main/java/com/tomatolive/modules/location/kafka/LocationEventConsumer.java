package com.tomatolive.modules.location.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.modules.location.dto.LocationUpdateEvent;
import com.tomatolive.modules.location.service.LocationSseService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes rider location updates from Kafka and pushes them to active SSE subscribers.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LocationEventConsumer {

    private final LocationSseService locationSseService;
    private final ObjectMapper objectMapper;

    @KafkaListener(
            topics = LocationEventProducer.TOPIC_LOCATION_UPDATES,
            groupId = "location-tracking-group"
    )
    public void consumeLocationUpdate(String message) {
        try {
            LocationUpdateEvent event = objectMapper.readValue(message, LocationUpdateEvent.class);
            locationSseService.sendLocationUpdate(event.getOrderId(), event);
        } catch (JsonProcessingException e) {
            log.error("Failed to deserialize location event from Kafka: {}", e.getMessage());
        }
    }
}
package com.tomatolive.modules.location.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.modules.location.dto.LocationUpdateEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Publishes rider location updates to Kafka so tracking broadcasts stay decoupled and fast.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LocationEventProducer {

    public static final String TOPIC_LOCATION_UPDATES = "rider-location-updates";

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;

    public void publishLocationUpdate(LocationUpdateEvent event) {
        try {
            String key = event.getOrderId().toString();
            String payload = objectMapper.writeValueAsString(event);
            kafkaTemplate.send(TOPIC_LOCATION_UPDATES, key, payload);
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize location event for order {}: {}", event.getOrderId(), e.getMessage());
        }
    }
}
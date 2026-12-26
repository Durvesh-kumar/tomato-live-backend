package com.tomatolive.modules.dispatch.kafka;

import com.tomatolive.modules.dispatch.service.DispatchService;
import com.tomatolive.modules.dispatch.service.RiderLocationRedisService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

/**
 * Async dispatch worker driven by Kafka.
 * Queries Redis Geo for the nearest online riders within 5 km and creates a 30-second offer.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DispatchKafkaConsumer {

    private static final double DEFAULT_SEARCH_RADIUS_KM = 5.0;
    private static final int MAX_CANDIDATE_RIDERS = 100;

    private final RiderLocationRedisService riderLocationRedisService;
    private final DispatchService dispatchService;

    @KafkaListener(
            topics = DispatchEventProducer.ORDER_READY_TOPIC,
            groupId = "tomato-live-dispatch-group"
    )
    public void handleOrderReady(OrderReadyEvent event) {
        log.info("Consumed OrderReadyEvent for orderId={}", event.orderId());

        List<UUID> nearbyRiders = riderLocationRedisService.findNearbyRiders(
                event.restaurantLat(),
                event.restaurantLng(),
                DEFAULT_SEARCH_RADIUS_KM,
                MAX_CANDIDATE_RIDERS
        );

        if (nearbyRiders.isEmpty()) {
            log.warn("No online riders found within {} km for orderId={}", DEFAULT_SEARCH_RADIUS_KM, event.orderId());
            return;
        }

        // Offer the order to the closest available rider with a 30-second acceptance timeout
        dispatchService.createOfferForNextRider(event.orderId(), nearbyRiders);
    }
}
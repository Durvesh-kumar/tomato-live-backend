package com.tomatolive.modules.dispatch.kafka;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

/**
 * Publishes order lifecycle events to Kafka so dispatch runs asynchronously.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DispatchEventProducer {

    public static final String ORDER_READY_TOPIC = "order-ready-dispatch";

    private final KafkaTemplate<String, OrderReadyEvent> kafkaTemplate;

    /**
     * Publishes an {@link OrderReadyEvent} keyed by orderId to preserve per-order ordering.
     */
    public void publishOrderReady(OrderReadyEvent event) {
        log.info("Publishing OrderReadyEvent to topic={} for orderId={}", ORDER_READY_TOPIC, event.orderId());
        kafkaTemplate.send(ORDER_READY_TOPIC, event.orderId().toString(), event);
    }
}
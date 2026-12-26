package com.tomatolive.modules.order.kafka;

import com.tomatolive.modules.order.service.OrderService;
import com.tomatolive.modules.payment.enums.PaymentStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentEventConsumer {

    private final OrderService orderService;

    @KafkaListener(
            topics = "payment-events",
            groupId = "${spring.kafka.consumer.group-id:tomatolive-order-group}"
    )
    public void consumePaymentEvent(Map<String, Object> event) {
        if (event == null || event.get("orderId") == null || event.get("eventType") == null) {
            log.warn("Ignoring malformed payment event: {}", event);
            return;
        }

        String eventTypeRaw = String.valueOf(event.get("eventType")).trim().toUpperCase(Locale.ROOT);
        String orderIdStr = String.valueOf(event.get("orderId")).trim();

        UUID orderId;
        try {
            orderId = UUID.fromString(orderIdStr);
        } catch (IllegalArgumentException ex) {
            log.warn("Ignoring payment event with invalid orderId={}", orderIdStr);
            return;
        }

        PaymentStatus status;
        try {
            status = PaymentStatus.valueOf(eventTypeRaw);
        } catch (IllegalArgumentException ex) {
            log.debug("Ignoring unknown payment eventType={} for orderId={}", eventTypeRaw, orderId);
            return;
        }

        switch (status) {
            case SUCCESS -> {
                log.info("Payment SUCCESS received for orderId={}. Advancing order state.", orderId);
                orderService.markPaymentSucceeded(orderId);
            }
            case FAILED -> {
                log.warn("Payment FAILED received for orderId={}. Updating failure state on order.", orderId);
                orderService.markPaymentFailed(orderId, "Payment failed via webhook");
            }
            case REFUNDED -> {
                log.info("Payment REFUNDED received for orderId={}. Updating refund state on order.", orderId);
                orderService.markPaymentRefunded(orderId, "Payment refunded");
            }
            case PENDING -> log.debug("Ignoring PENDING payment event for orderId={}", orderId);
        }
    }
}
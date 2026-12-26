package com.tomatolive.modules.support.service;

import com.tomatolive.modules.order.entity.Order;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.support.enums.DelayReason;
import dev.langchain4j.agent.tool.Tool;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SupportToolService {

    private final OrderRepository orderRepository;

    /**
     * Tool called by LangChain4j + Gemini to fetch real order details from the database.
     */
    @Tool("Fetches the real order status, delay reason, and estimated ETA in minutes for a given order ID.")
    public String getOrderDetailsForSupport(String orderIdStr) {
        UUID orderId;
        try {
            orderId = UUID.fromString(orderIdStr);
        } catch (IllegalArgumentException e) {
            return "INVALID_ORDER_ID: The provided order ID is not a valid UUID.";
        }

        Optional<Order> orderOpt = orderRepository.findById(orderId);
        if (orderOpt.isEmpty()) {
            return "NOT_FOUND: No order exists with ID " + orderIdStr;
        }

        Order order = orderOpt.get();
        String status = order.getStatus().name();
        DelayReason delayReason = classifyDelayReason(order);
        Integer etaMinutes = estimateEtaMinutes(order);

        return String.format(
                "orderId=%s, status=%s, delayReason=%s, estimatedEtaMinutes=%s",
                order.getId(),
                status,
                delayReason.name(),
                etaMinutes != null ? etaMinutes : "N/A"
        );
    }

    /**
     * Classifies delay reason for ops based on real order status and elapsed time.
     */
    public DelayReason classifyDelayReason(Order order) {
        if (order == null || order.getStatus() == null) {
            return DelayReason.UNKNOWN;
        }

        String status = order.getStatus().name();
        long minutesSinceUpdate = order.getUpdatedAt() == null
                ? 0
                : Math.max(0, Duration.between(order.getUpdatedAt(), Instant.now()).toMinutes());

        return switch (status) {
            case "CANCELLED" -> DelayReason.ORDER_CANCELLED;
            case "PAYMENT_PENDING" -> DelayReason.PAYMENT_PENDING;
            case "PLACED", "ACCEPTED" -> minutesSinceUpdate > 15
                    ? DelayReason.RESTAURANT_PREP_DELAY
                    : DelayReason.NO_DELAY;
            case "READY" -> minutesSinceUpdate > 5
                    ? DelayReason.RIDER_UNAVAILABLE
                    : DelayReason.NO_DELAY;
            case "PICKED_UP" -> minutesSinceUpdate > 25
                    ? DelayReason.TRAFFIC_OR_DISTANCE
                    : DelayReason.NO_DELAY;
            case "DELIVERED" -> DelayReason.NO_DELAY;
            default -> DelayReason.UNKNOWN;
        };
    }

    /**
     * Estimates remaining ETA in minutes from the current order status.
     */
    public Integer estimateEtaMinutes(Order order) {
        if (order == null || order.getStatus() == null) {
            return null;
        }

        return switch (order.getStatus().name()) {
            case "PLACED", "ACCEPTED" -> 30;
            case "READY" -> 20;
            case "PICKED_UP" -> 12;
            default -> null;
        };
    }
}
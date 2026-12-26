package com.tomatolive.modules.support.service.impl;

import com.tomatolive.modules.order.entity.Order;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.support.dto.SupportAskRequest;
import com.tomatolive.modules.support.dto.SupportAskResponse;
import com.tomatolive.modules.support.enums.DelayReason;
import com.tomatolive.modules.support.service.SupportAiAssistant;
import com.tomatolive.modules.support.service.SupportService;
import com.tomatolive.modules.support.service.SupportToolService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class SupportServiceImpl implements SupportService {

    private final OrderRepository orderRepository;
    private final SupportToolService supportToolService;
    private final SupportAiAssistant supportAiAssistant;

    @Override
    public SupportAskResponse askSupport(SupportAskRequest request) {
        Optional<Order> orderOpt = orderRepository.findById(request.orderId());
        log.info("Found order? {}", orderOpt.isPresent());

        if (orderOpt.isEmpty()) {
            return SupportAskResponse.builder()
                    .orderId(request.orderId())
                    .currentStatus("NOT_FOUND")
                    .answer("We could not find an order with ID " + request.orderId() + ".")
                    .delayReason(DelayReason.UNKNOWN)
                    .estimatedEtaMinutes(null)
                    .grounded(true)
                    .build();
        }

        Order order = orderOpt.get();
        String status = order.getStatus().name();
        DelayReason delayReason = supportToolService.classifyDelayReason(order);
        Integer etaMinutes = supportToolService.estimateEtaMinutes(order);

        String answer;
        try {
            // Primary path: LangChain4j + Gemini using @Tool to fetch real order data
            answer = supportAiAssistant.answerOrderQuestion(
                    order.getId().toString(),
                    request.question()
            );
        } catch (Exception ex) {
            log.warn("Gemini support call failed for order {}. Falling back to deterministic response.",
                    order.getId(), ex);
            // Fallback so the API keeps working even without GEMINI_API_KEY or during rate limits
            answer = buildFallbackAnswer(request.question(), status, delayReason, etaMinutes);
        }

        return SupportAskResponse.builder()
                .orderId(order.getId())
                .currentStatus(status)
                .answer(answer)
                .delayReason(delayReason)
                .estimatedEtaMinutes(etaMinutes)
                .grounded(true)
                .build();
    }

    private String buildFallbackAnswer(String question, String status, DelayReason delayReason, Integer etaMinutes) {
        String lowerQuestion = question == null ? "" : question.toLowerCase();

        if (lowerQuestion.contains("late") || lowerQuestion.contains("delay") || lowerQuestion.contains("why")) {
            return switch (delayReason) {
                case NO_DELAY -> "Your order is currently in " + status + " status and appears to be on track."
                        + (etaMinutes != null ? " Estimated ETA: " + etaMinutes + " minutes." : "");
                case RESTAURANT_PREP_DELAY -> "Your order is still in " + status + " status due to a delay in restaurant preparation.";
                case RIDER_UNAVAILABLE -> "Your order is READY, but we are currently waiting for an available rider to accept it.";
                case TRAFFIC_OR_DISTANCE -> "Your order is PICKED_UP and on the way, but taking longer than usual due to traffic or distance.";
                case PAYMENT_PENDING -> "Your order cannot proceed because the payment is still pending.";
                case ORDER_CANCELLED -> "This order has been cancelled.";
                default -> "Your order is currently in " + status + " status. We do not have additional delay details right now.";
            };
        }

        String etaText = etaMinutes != null ? " Estimated delivery in ~" + etaMinutes + " minutes." : "";
        return "Your order is currently in " + status + " status." + etaText;
    }
}
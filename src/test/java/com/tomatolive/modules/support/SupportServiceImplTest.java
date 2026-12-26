package com.tomatolive.modules.support;

import com.tomatolive.modules.order.entity.Order;
import com.tomatolive.modules.order.enums.OrderStatus;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.support.dto.SupportAskRequest;
import com.tomatolive.modules.support.dto.SupportAskResponse;
import com.tomatolive.modules.support.enums.DelayReason;
import com.tomatolive.modules.support.service.SupportAiAssistant;
import com.tomatolive.modules.support.service.SupportToolService;
import com.tomatolive.modules.support.service.impl.SupportServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SupportServiceImplTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private SupportToolService supportToolService;

    @Mock
    private SupportAiAssistant supportAiAssistant;

    @InjectMocks
    private SupportServiceImpl supportService;

    @Test
    @DisplayName("Should return NOT_FOUND when order does not exist (no invented status)")
    void askSupport_shouldReturnNotFound_whenOrderMissing() {
        UUID orderId = UUID.randomUUID();
        when(orderRepository.findById(orderId)).thenReturn(Optional.empty());

        SupportAskRequest request = SupportAskRequest.builder()
                .orderId(orderId)
                .question("Where is my order?")
                .build();

        SupportAskResponse response = supportService.askSupport(request);

        assertThat(response.currentStatus()).isEqualTo("NOT_FOUND");
        assertThat(response.delayReason()).isEqualTo(DelayReason.UNKNOWN);
        assertThat(response.grounded()).isTrue();
    }

    @Test
    @DisplayName("Should return AI answer when Gemini call succeeds")
    void askSupport_shouldReturnAiAnswer_whenGeminiSucceeds() {
        UUID orderId = UUID.randomUUID();
        Order order = new Order();
        order.setId(orderId);
        order.setStatus(OrderStatus.READY);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(supportToolService.classifyDelayReason(any(Order.class))).thenReturn(DelayReason.RIDER_UNAVAILABLE);
        when(supportToolService.estimateEtaMinutes(any(Order.class))).thenReturn(20);
        when(supportAiAssistant.answerOrderQuestion(anyString(), anyString()))
                .thenReturn("Your order is READY, waiting for a rider.");

        SupportAskRequest request = SupportAskRequest.builder()
                .orderId(orderId)
                .question("Why is it late?")
                .build();

        SupportAskResponse response = supportService.askSupport(request);

        assertThat(response.currentStatus()).isEqualTo("READY");
        assertThat(response.delayReason()).isEqualTo(DelayReason.RIDER_UNAVAILABLE);
        assertThat(response.answer()).contains("READY");
        assertThat(response.grounded()).isTrue();
    }

    @Test
    @DisplayName("Should fall back to deterministic response when API key is missing or Gemini fails")
    void askSupport_shouldUseFallback_whenGeminiThrowsException() {
        UUID orderId = UUID.randomUUID();
        Order order = new Order();
        order.setId(orderId);
        order.setStatus(OrderStatus.READY);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(supportToolService.classifyDelayReason(any(Order.class))).thenReturn(DelayReason.RIDER_UNAVAILABLE);
        when(supportToolService.estimateEtaMinutes(any(Order.class))).thenReturn(20);
        when(supportAiAssistant.answerOrderQuestion(anyString(), anyString()))
                .thenThrow(new RuntimeException("GEMINI_API_KEY missing"));

        SupportAskRequest request = SupportAskRequest.builder()
                .orderId(orderId)
                .question("Why is it late?")
                .build();

        SupportAskResponse response = supportService.askSupport(request);

        assertThat(response.currentStatus()).isEqualTo("READY");
        assertThat(response.delayReason()).isEqualTo(DelayReason.RIDER_UNAVAILABLE);
        assertThat(response.answer()).contains("waiting for an available rider");
        assertThat(response.grounded()).isTrue();
    }
}
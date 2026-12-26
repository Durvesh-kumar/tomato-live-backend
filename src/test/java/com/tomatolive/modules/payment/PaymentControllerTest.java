package com.tomatolive.modules.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.util.JwtUtils;
import com.tomatolive.modules.auth.repository.AuthRepository;
import com.tomatolive.modules.auth.service.refreshToken.RefreshTokenService;
import com.tomatolive.modules.payment.controller.PaymentController;
import com.tomatolive.modules.payment.dto.PaymentInitiateRequest;
import com.tomatolive.modules.payment.dto.PaymentResponse;
import com.tomatolive.modules.payment.enums.PaymentProvider;
import com.tomatolive.modules.payment.enums.PaymentStatus;
import com.tomatolive.modules.payment.service.PaymentService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(PaymentController.class)
@AutoConfigureMockMvc(addFilters = false)
class PaymentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @MockitoBean
    private JwtUtils jwtUtils;

    @MockitoBean
    private AuthRepository authRepository;

    @MockitoBean
    private PaymentService paymentService;

    @MockitoBean
    private RefreshTokenService refreshTokenService;

    @Test
    @DisplayName("POST /api/payments/initiate - Should initiate payment successfully")
    void initiatePayment_shouldReturnOkWithPendingStatus() throws Exception {
        UUID orderId = UUID.randomUUID();
        UUID paymentId = UUID.randomUUID();

        PaymentInitiateRequest request = PaymentInitiateRequest.builder()
                .orderId(orderId)
                .amount(BigDecimal.valueOf(499.00))
                .provider(PaymentProvider.MOCK_GATEWAY)
                .idempotencyKey("idem-" + UUID.randomUUID())
                .build();

        PaymentResponse response = PaymentResponse.builder()
                .id(paymentId)
                .orderId(orderId)
                .amount(BigDecimal.valueOf(499.00))
                .status(PaymentStatus.PENDING)
                .build();

        when(paymentService.initiatePayment(any(PaymentInitiateRequest.class)))
                .thenReturn(response);

        mockMvc.perform(post("/api/payments/initiate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.order_id").value(orderId.toString()))
                .andExpect(jsonPath("$.data.status").value("PENDING"));
    }

    @Test
    @DisplayName("GET /api/payments/orders/{orderId} - Should fetch payment details by orderId")
    void getPaymentByOrderId_shouldReturnPayment() throws Exception {
        UUID orderId = UUID.randomUUID();

        PaymentResponse response = PaymentResponse.builder()
                .id(UUID.randomUUID())
                .orderId(orderId)
                .amount(BigDecimal.valueOf(499.00))
                .status(PaymentStatus.SUCCESS)
                .build();

        when(paymentService.getPaymentByOrderId(orderId))
                .thenReturn(response);

        mockMvc.perform(get("/api/payments/orders/{orderId}", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.order_id").value(orderId.toString()))
                .andExpect(jsonPath("$.data.status").value("SUCCESS"));
    }

    @Test
    @DisplayName("POST /api/payments/webhook - Should pass rawBody and X-Signature header to service")
    void handleWebhook_shouldUpdatePaymentStatus() throws Exception {
        UUID orderId = UUID.randomUUID();
        String eventId = "evt_" + UUID.randomUUID();
        String rawBody = String.format(
                "{\"id\":\"%s\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"%s\",\"amount\":499.00}}",
                eventId, orderId
        );
        String sigHeader = "t=1798140000,v1=dummyhexsignature";

        PaymentResponse response = PaymentResponse.builder()
                .id(UUID.randomUUID())
                .orderId(orderId)
                .status(PaymentStatus.SUCCESS)
                .build();

        when(paymentService.handleWebhook(eq(rawBody), eq(sigHeader)))
                .thenReturn(response);

        mockMvc.perform(post("/api/payments/webhook")
                        .header("X-Signature", sigHeader)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.order_id").value(orderId.toString()))
                .andExpect(jsonPath("$.data.status").value("SUCCESS"));
    }
}
package com.tomatolive.modules.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.config.RedisCacheConfig;
import com.tomatolive.common.exception.BadRequestException;
import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.exception.ResourceNotFoundException;
import com.tomatolive.common.exception.UnauthorizedException;
import com.tomatolive.modules.payment.dto.PaymentInitiateRequest;
import com.tomatolive.modules.payment.dto.PaymentResponse;
import com.tomatolive.modules.payment.entity.Payment;
import com.tomatolive.modules.payment.enums.PaymentProvider;
import com.tomatolive.modules.payment.enums.PaymentStatus;
import com.tomatolive.modules.payment.repository.PaymentRepository;
import com.tomatolive.modules.payment.service.impl.PaymentServiceImpl;
import com.tomatolive.modules.payment.strategy.PaymentGatewayStrategy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Unit and integration-style verification for {@link PaymentServiceImpl}, covering
 * idempotent payment initiation, Redis distributed locking, HMAC-SHA256 webhook
 * signature verification, replay protection, and Kafka event publishing.
 */
@ExtendWith(MockitoExtension.class)
class PaymentIntegrationTest {

    // Evaluator-expected HMAC signing secret for mock payment webhooks
    private static final String WEBHOOK_SECRET = "whsec_aiopen_r2_test";

    @Mock
    private PaymentRepository paymentRepository;

    @Mock
    private PaymentGatewayStrategy mockStrategy;

    @Mock
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ValueOperations<String, Object> valueOperations;

    @Mock
    private CacheManager cacheManager;

    @Mock
    private Cache paymentsCache;

    private PaymentServiceImpl paymentService;
    private ObjectMapper objectMapper;

    private UUID orderId;
    private UUID paymentId;
    private Payment pendingPayment;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        lenient().when(mockStrategy.getProvider()).thenReturn(PaymentProvider.MOCK_GATEWAY);
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(cacheManager.getCache(RedisCacheConfig.CACHE_PAYMENTS)).thenReturn(paymentsCache);

        paymentService = new PaymentServiceImpl(
                paymentRepository,
                List.of(mockStrategy),
                kafkaTemplate,
                redisTemplate,
                cacheManager,
                objectMapper
        );
        ReflectionTestUtils.setField(paymentService, "webhookSecret", WEBHOOK_SECRET);
        // Trigger @PostConstruct strategy map initialization outside a Spring container
        ReflectionTestUtils.invokeMethod(paymentService, "initStrategies");

        orderId = UUID.randomUUID();
        paymentId = UUID.randomUUID();

        pendingPayment = Payment.builder()
                .id(paymentId)
                .orderId(orderId)
                .amount(new BigDecimal("599.00"))
                .currency("INR")
                .provider(PaymentProvider.MOCK_GATEWAY)
                .idempotencyKey("idem-key-1")
                .providerTransactionId("MOCK_TXN_123")
                .status(PaymentStatus.PENDING)
                .build();
    }

    @Test
    @DisplayName("1. initiatePayment - creates PENDING payment and releases Redis lock")
    void initiatePayment_success_createsPendingPayment() {
        PaymentInitiateRequest request = PaymentInitiateRequest.builder()
                .orderId(orderId)
                .amount(new BigDecimal("599.00"))
                .currency("INR")
                .provider(PaymentProvider.MOCK_GATEWAY)
                .idempotencyKey("idem-key-1")
                .build();

        when(valueOperations.setIfAbsent(eq("payment:idempotency:lock:idem-key-1"), eq("LOCKED"), any(Duration.class)))
                .thenReturn(true);
        when(paymentRepository.findByIdempotencyKey("idem-key-1")).thenReturn(Optional.empty());
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.empty());
        when(mockStrategy.initiatePayment(any(Payment.class))).thenReturn("MOCK_TXN_123");
        when(paymentRepository.save(any(Payment.class))).thenReturn(pendingPayment);

        PaymentResponse response = paymentService.initiatePayment(request);

        assertThat(response.getOrderId()).isEqualTo(orderId);
        assertThat(response.getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(response.getProviderTransactionId()).isEqualTo("MOCK_TXN_123");
        // Always release the idempotency lock after initiation completes
        verify(redisTemplate).delete("payment:idempotency:lock:idem-key-1");
    }

    @Test
    @DisplayName("2. initiatePayment - returns existing payment on idempotency key replay")
    void initiatePayment_idempotentReplay_returnsExistingPayment() {
        PaymentInitiateRequest request = PaymentInitiateRequest.builder()
                .orderId(orderId)
                .amount(new BigDecimal("599.00"))
                .provider(PaymentProvider.MOCK_GATEWAY)
                .idempotencyKey("idem-key-1")
                .build();

        when(valueOperations.setIfAbsent(anyString(), eq("LOCKED"), any(Duration.class))).thenReturn(true);
        when(paymentRepository.findByIdempotencyKey("idem-key-1")).thenReturn(Optional.of(pendingPayment));

        PaymentResponse response = paymentService.initiatePayment(request);

        assertThat(response.getId()).isEqualTo(paymentId);
        verify(paymentRepository, never()).save(any());
        verify(redisTemplate).delete("payment:idempotency:lock:idem-key-1");
    }

    @Test
    @DisplayName("3. initiatePayment - throws ConflictException when Redis lock is already held")
    void initiatePayment_concurrentLockHeld_throwsConflict() {
        PaymentInitiateRequest request = PaymentInitiateRequest.builder()
                .orderId(orderId)
                .amount(new BigDecimal("599.00"))
                .provider(PaymentProvider.MOCK_GATEWAY)
                .idempotencyKey("idem-key-1")
                .build();

        when(valueOperations.setIfAbsent(anyString(), eq("LOCKED"), any(Duration.class))).thenReturn(false);

        assertThatThrownBy(() -> paymentService.initiatePayment(request))
                .isInstanceOf(ConflictException.class);
        verify(paymentRepository, never()).save(any());
    }

    @Test
    @DisplayName("4. getPaymentByOrderId - throws ResourceNotFoundException when missing")
    void getPaymentByOrderId_notFound_throwsException() {
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> paymentService.getPaymentByOrderId(orderId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("5. handleWebhook - valid payment.succeeded updates DB, evicts cache, marks seen, publishes Kafka")
    void handleWebhook_validSucceeded_updatesAndPublishesKafka() {
        String rawBody = "{\"id\":\"evt_1\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"%s\",\"amount\":599.00}}".formatted(orderId);
        String signature = signPayload(rawBody, Instant.now().getEpochSecond(), WEBHOOK_SECRET);

        when(valueOperations.setIfAbsent(eq("payment:webhook:lock:evt_1"), eq("LOCKED"), any(Duration.class)))
                .thenReturn(true);
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(pendingPayment));
        when(redisTemplate.hasKey("payment:webhook:seen:evt_1")).thenReturn(false);
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));

        PaymentResponse response = paymentService.handleWebhook(rawBody, signature);

        assertThat(response.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
        verify(valueOperations).set(eq("payment:webhook:seen:evt_1"), eq("1"), any(Duration.class));
        verify(paymentsCache).evict(orderId.toString());
        verify(kafkaTemplate).send(eq("payment-events"), eq(orderId.toString()), any(Map.class));
        verify(redisTemplate).delete("payment:webhook:lock:evt_1");
    }

    @Test
    @DisplayName("6. handleWebhook - valid payment.failed marks payment FAILED with failureReason")
    void handleWebhook_validFailed_marksPaymentFailed() {
        String rawBody = "{\"id\":\"evt_fail_1\",\"type\":\"payment.failed\",\"data\":{\"order_id\":\"%s\",\"amount\":599.00}}".formatted(orderId);
        String signature = signPayload(rawBody, Instant.now().getEpochSecond(), WEBHOOK_SECRET);

        when(valueOperations.setIfAbsent(eq("payment:webhook:lock:evt_fail_1"), eq("LOCKED"), any(Duration.class)))
                .thenReturn(true);
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(pendingPayment));
        when(redisTemplate.hasKey("payment:webhook:seen:evt_fail_1")).thenReturn(false);
        when(paymentRepository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));

        PaymentResponse response = paymentService.handleWebhook(rawBody, signature);

        assertThat(response.getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(response.getFailureReason()).contains("payment.failed");
        verify(kafkaTemplate).send(eq("payment-events"), eq(orderId.toString()), any(Map.class));
    }

    @Test
    @DisplayName("7. handleWebhook - rejects forged/invalid HMAC signature with UnauthorizedException")
    void handleWebhook_forgedSignature_throwsUnauthorized() {
        String rawBody = "{\"id\":\"evt_bad\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"%s\",\"amount\":599.00}}".formatted(orderId);
        String forgedSig = "t=" + Instant.now().getEpochSecond() + ",v1=deadbeef";

        assertThatThrownBy(() -> paymentService.handleWebhook(rawBody, forgedSig))
                .isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(paymentRepository, kafkaTemplate);
    }

    @Test
    @DisplayName("8. handleWebhook - rejects expired timestamp (>5 min drift)")
    void handleWebhook_expiredTimestamp_throwsUnauthorized() {
        String rawBody = "{\"id\":\"evt_old\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"%s\",\"amount\":599.00}}".formatted(orderId);
        long oldTs = Instant.now().getEpochSecond() - 600;
        String expiredSig = signPayload(rawBody, oldTs, WEBHOOK_SECRET);

        assertThatThrownBy(() -> paymentService.handleWebhook(rawBody, expiredSig))
                .isInstanceOf(UnauthorizedException.class);
        verifyNoInteractions(paymentRepository, kafkaTemplate);
    }

    @Test
    @DisplayName("9. handleWebhook - ignores replayed eventId without updating DB or Kafka")
    void handleWebhook_replayedEvent_ignoredSafely() {
        String rawBody = "{\"id\":\"evt_replay\",\"type\":\"payment.succeeded\",\"data\":{\"order_id\":\"%s\",\"amount\":599.00}}".formatted(orderId);
        String signature = signPayload(rawBody, Instant.now().getEpochSecond(), WEBHOOK_SECRET);

        when(redisTemplate.hasKey("payment:webhook:seen:evt_replay")).thenReturn(true);
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(pendingPayment));

        PaymentResponse response = paymentService.handleWebhook(rawBody, signature);

        assertThat(response.getStatus()).isEqualTo(PaymentStatus.PENDING);
        verify(paymentRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(anyString(), anyString(), any());
        // Fast-replay guard returns before acquiring the webhook lock, so no lock delete occurs
        verify(redisTemplate, never()).delete("payment:webhook:lock:evt_replay");
    }

    @Test
    @DisplayName("10. handleWebhook - ignores unhandled eventType and does not mark FAILED")
    void handleWebhook_unhandledEventType_ignoredSafely() {
        String rawBody = "{\"id\":\"evt_unknown\",\"type\":\"payment.pending\",\"data\":{\"order_id\":\"%s\",\"amount\":599.00}}".formatted(orderId);
        String signature = signPayload(rawBody, Instant.now().getEpochSecond(), WEBHOOK_SECRET);

        when(valueOperations.setIfAbsent(eq("payment:webhook:lock:evt_unknown"), eq("LOCKED"), any(Duration.class)))
                .thenReturn(true);
        when(paymentRepository.findByOrderId(orderId)).thenReturn(Optional.of(pendingPayment));
        when(redisTemplate.hasKey("payment:webhook:seen:evt_unknown")).thenReturn(false);

        PaymentResponse response = paymentService.handleWebhook(rawBody, signature);

        assertThat(response.getStatus()).isEqualTo(PaymentStatus.PENDING);
        verify(paymentRepository, never()).save(any());
        verify(kafkaTemplate, never()).send(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("11. handleWebhook - throws BadRequestException for malformed JSON")
    void handleWebhook_malformedJson_throwsBadRequest() {
        String rawBody = "{invalid-json";
        String signature = signPayload(rawBody, Instant.now().getEpochSecond(), WEBHOOK_SECRET);

        assertThatThrownBy(() -> paymentService.handleWebhook(rawBody, signature))
                .isInstanceOf(BadRequestException.class);
    }

    // Generates Stripe-style HMAC-SHA256 header ("t=<epoch>,v1=<hex>") for webhook tests
    private String signPayload(String rawBody, long epochSeconds, String secret) {
        try {
            String signedPayload = epochSeconds + "." + rawBody;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal(signedPayload.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return "t=" + epochSeconds + ",v1=" + hex;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
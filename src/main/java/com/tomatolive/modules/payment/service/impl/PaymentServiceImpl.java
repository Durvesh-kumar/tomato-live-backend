package com.tomatolive.modules.payment.service.impl;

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
import com.tomatolive.modules.payment.service.PaymentService;
import com.tomatolive.modules.payment.strategy.PaymentGatewayStrategy;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Core implementation of {@link PaymentService} applying:
 * <ul>
 *     <li><b>Redis Cache Integration:</b> Uses Spring's {@code @Cacheable} and {@code @CacheEvict} backed by {@code RedisCacheConfig}.</li>
 *     <li><b>Redis Distributed Locking:</b> Prevents race conditions on concurrent payment initiation and webhook callbacks.</li>
 *     <li><b>Idempotency:</b> Prevents duplicate charges on client retries.</li>
 *     <li><b>Strategy Pattern:</b> Decouples payment orchestration from specific gateways.</li>
 *     <li><b>State Machine Guard:</b> Prevents invalid overwrites of terminal payment states.</li>
 *     <li><b>Event-Driven Messaging:</b> Publishes payment lifecycle events to Kafka.</li>
 * </ul>
 */


@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentServiceImpl implements PaymentService {

    private static final String DEFAULT_CURRENCY = "INR";
    private static final String PAYMENT_EVENTS_TOPIC = "payment-events";
    private static final String IDEMPOTENCY_LOCK_PREFIX = "payment:idempotency:lock:";
    private static final String WEBHOOK_LOCK_PREFIX = "payment:webhook:lock:";
    private static final String WEBHOOK_SEEN_PREFIX = "payment:webhook:seen:";
    private static final Duration LOCK_TTL = Duration.ofSeconds(15);
    private static final Duration SEEN_EVENT_TTL = Duration.ofHours(24);
    private static final long MAX_TIMESTAMP_DRIFT_SECONDS = 300; // 5 minutes

    private final PaymentRepository paymentRepository;
    private final List<PaymentGatewayStrategy> strategies;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final RedisTemplate<String, Object> redisTemplate;
    private final CacheManager cacheManager;
    private final ObjectMapper objectMapper;

    private final Map<PaymentProvider, PaymentGatewayStrategy> strategyMap = new EnumMap<>(PaymentProvider.class);

    @Value("${payment.mock.webhook-secret:whsec_aiopen_r2_test}")
    private String webhookSecret;

    @PostConstruct
    void initStrategies() {
        for (PaymentGatewayStrategy strategy : strategies) {
            PaymentGatewayStrategy existing = strategyMap.putIfAbsent(strategy.getProvider(), strategy);
            if (existing != null) {
                throw new IllegalStateException("Duplicate PaymentGatewayStrategy for provider: " + strategy.getProvider());
            }
        }
    }

    @Override
    @Transactional
    @CacheEvict(value = RedisCacheConfig.CACHE_PAYMENTS, key = "#request.orderId.toString()")
    public PaymentResponse initiatePayment(PaymentInitiateRequest request) {
        if (request == null || request.getOrderId() == null || request.getIdempotencyKey() == null || request.getIdempotencyKey().isBlank()) {
            throw new BadRequestException("INVALID_PAYMENT_REQUEST", "orderId and idempotencyKey are required");
        }
        if (request.getAmount() == null || request.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BadRequestException("INVALID_AMOUNT", "Payment amount must be greater than zero");
        }

        String lockKey = IDEMPOTENCY_LOCK_PREFIX + request.getIdempotencyKey();
        Boolean lockAcquired = redisTemplate.opsForValue().setIfAbsent(lockKey, "LOCKED", LOCK_TTL);
        if (Boolean.FALSE.equals(lockAcquired)) {
            log.warn("Concurrent payment initiation blocked by Redis lock for key={}", request.getIdempotencyKey());
            throw new ConflictException(
                    "PAYMENT_IN_PROGRESS",
                    "A payment request with this idempotency key is already being processed."
            );
        }

        try {
            Optional<Payment> existingPayment = paymentRepository.findByIdempotencyKey(request.getIdempotencyKey());
            if (existingPayment.isPresent()) {
                log.info("Idempotent payment request detected for key={}", request.getIdempotencyKey());
                return mapToResponse(existingPayment.get());
            }

            Optional<Payment> existingForOrder = paymentRepository.findByOrderId(request.getOrderId());
            if (existingForOrder.isPresent()) {
                Payment p = existingForOrder.get();
                if (p.getStatus() == PaymentStatus.SUCCESS || p.getStatus() == PaymentStatus.PENDING) {
                    return mapToResponse(p);
                }
            }

            Payment payment = Payment.builder()
                    .orderId(request.getOrderId())
                    .amount(request.getAmount())
                    .currency(request.getCurrency() != null && !request.getCurrency().isBlank()
                            ? request.getCurrency().trim().toUpperCase(Locale.ROOT)
                            : DEFAULT_CURRENCY)
                    .provider(request.getProvider())
                    .idempotencyKey(request.getIdempotencyKey())
                    .status(PaymentStatus.PENDING)
                    .build();

            PaymentGatewayStrategy strategy = resolveStrategy(request.getProvider());
            String providerTransactionId = strategy.initiatePayment(payment);
            payment.setProviderTransactionId(providerTransactionId);

            Payment savedPayment = paymentRepository.save(payment);
            log.info("Payment initiated successfully: paymentId={}, orderId={}, providerTxnId={}",
                    savedPayment.getId(), savedPayment.getOrderId(), providerTransactionId);

            return mapToResponse(savedPayment);
        } finally {
            redisTemplate.delete(lockKey);
        }
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = RedisCacheConfig.CACHE_PAYMENTS, key = "#orderId.toString()")
    public PaymentResponse getPaymentByOrderId(UUID orderId) {
        log.debug("Cache miss for orderId={}, fetching payment from database", orderId);
        Payment payment = paymentRepository.findByOrderId(orderId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "PAYMENT_NOT_FOUND",
                        "Payment not found for orderId: " + orderId
                ));
        return mapToResponse(payment);
    }

    @Override
    @Transactional
    public PaymentResponse handleWebhook(String rawBody, String signatureHeader) {
        // 1. Verify HMAC-SHA256 X-Signature header BEFORE touching Redis or DB
        if (rawBody == null || rawBody.isBlank() || signatureHeader == null
                || !verifyHmacSignature(rawBody, signatureHeader, webhookSecret)) {
            log.warn("Rejected webhook due to missing or invalid X-Signature header");
            throw new UnauthorizedException("INVALID_WEBHOOK_SIGNATURE", "Invalid webhook signature");
        }

        // 2. Parse raw JSON body matching contract:
        //    {"id": "...", "type": "payment.succeeded", "data": {"order_id": "...", "amount": ...}}
        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (Exception ex) {
            throw new BadRequestException("INVALID_WEBHOOK_PAYLOAD", "Malformed JSON webhook body");
        }

        String eventId = root.path("id").asText(null);
        String eventType = root.path("type").asText("");
        JsonNode dataNode = root.path("data");
        String orderIdStr = dataNode.path("order_id").asText(null);

        if (eventId == null || eventId.isBlank() || orderIdStr == null || orderIdStr.isBlank()) {
            throw new BadRequestException("INVALID_WEBHOOK_PAYLOAD", "Missing required fields: id or data.order_id");
        }

        UUID orderId;
        try {
            orderId = UUID.fromString(orderIdStr.trim());
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException("INVALID_ORDER_ID", "data.order_id must be a valid UUID");
        }

        // 3. Fast replay check BEFORE acquiring lock
        String seenKey = WEBHOOK_SEEN_PREFIX + eventId;
        if (Boolean.TRUE.equals(redisTemplate.hasKey(seenKey))) {
            log.info("Ignoring replayed webhook eventId={} for orderId={}", eventId, orderId);
            Payment existing = paymentRepository.findByOrderId(orderId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "PAYMENT_NOT_FOUND",
                            "Payment not found for orderId: " + orderId
                    ));
            return mapToResponse(existing);
        }

        // 4. Acquire Redis distributed lock for this webhook event
        String lockKey = WEBHOOK_LOCK_PREFIX + eventId;
        Boolean lockAcquired = redisTemplate.opsForValue().setIfAbsent(lockKey, "LOCKED", LOCK_TTL);
        if (Boolean.FALSE.equals(lockAcquired)) {
            log.warn("Concurrent webhook blocked by Redis lock for eventId={}", eventId);
            throw new ConflictException(
                    "WEBHOOK_IN_PROGRESS",
                    "Webhook event is already being processed."
            );
        }

        try {
            Payment payment = paymentRepository.findByOrderId(orderId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "PAYMENT_NOT_FOUND",
                            "Payment not found for orderId: " + orderId
                    ));

            // 5. Double-check replay protection inside lock
            if (Boolean.TRUE.equals(redisTemplate.hasKey(seenKey))) {
                log.info("Ignoring replayed webhook eventId={} inside lock for orderId={}", eventId, orderId);
                return mapToResponse(payment);
            }

            // 6. Optional amount sanity check when amount is provided in webhook payload
            if (dataNode.hasNonNull("amount")) {
                BigDecimal webhookAmount = dataNode.get("amount").decimalValue();
                if (payment.getAmount() != null && webhookAmount.compareTo(payment.getAmount()) != 0) {
                    throw new BadRequestException(
                            "AMOUNT_MISMATCH",
                            "Webhook amount does not match initiated payment amount"
                    );
                }
            }

            // 7. Enforce state-machine integrity: never overwrite terminal states
            if (payment.getStatus() == PaymentStatus.SUCCESS || payment.getStatus() == PaymentStatus.REFUNDED) {
                redisTemplate.opsForValue().set(seenKey, "1", SEEN_EVENT_TTL);
                log.info("Ignoring webhook because payment {} is already in terminal state {}",
                        payment.getId(), payment.getStatus());
                return mapToResponse(payment);
            }

            // 8. Strict eventType validation
            PaymentStatus newStatus;
            if ("payment.succeeded".equalsIgnoreCase(eventType)) {
                newStatus = PaymentStatus.SUCCESS;
            } else if ("payment.failed".equalsIgnoreCase(eventType)) {
                newStatus = PaymentStatus.FAILED;
            } else {
                log.info("Ignoring unhandled webhook eventType={} for orderId={}", eventType, orderId);
                return mapToResponse(payment);
            }

            // 9. Persist status update
            payment.setStatus(newStatus);
            if (newStatus == PaymentStatus.FAILED) {
                payment.setFailureReason("Webhook event: " + eventType);
            }
            Payment updatedPayment = paymentRepository.save(payment);

            // 10. Mark event as seen for 24h & evict stale cache
            redisTemplate.opsForValue().set(seenKey, "1", SEEN_EVENT_TTL);
            Cache cache = cacheManager.getCache(RedisCacheConfig.CACHE_PAYMENTS);
            if (cache != null) {
                cache.evict(updatedPayment.getOrderId().toString());
            }

            // 11. Publish Kafka event AFTER DB transaction commits to avoid ghost events on rollback
            Map<String, Object> eventPayload = Map.of(
                    "eventType", updatedPayment.getStatus().name(),
                    "orderId", updatedPayment.getOrderId().toString(),
                    "paymentId", updatedPayment.getId().toString(),
                    "amount", updatedPayment.getAmount()
            );
            String key = updatedPayment.getOrderId().toString();

            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        kafkaTemplate.send(PAYMENT_EVENTS_TOPIC, key, eventPayload);
                    }
                });
            } else {
                kafkaTemplate.send(PAYMENT_EVENTS_TOPIC, key, eventPayload);
            }

            log.info("Payment webhook processed: orderId={}, status={}",
                    updatedPayment.getOrderId(), updatedPayment.getStatus());

            return mapToResponse(updatedPayment);
        } finally {
            redisTemplate.delete(lockKey);
        }
    }

    private boolean verifyHmacSignature(String rawBody, String signatureHeader, String secret) {
        if (rawBody == null || signatureHeader == null || secret == null || secret.isBlank()) {
            return false;
        }
        try {
            String timestamp = null;
            String receivedSig = null;

            for (String part : signatureHeader.split(",")) {
                String[] kv = part.split("=", 2);
                if (kv.length == 2) {
                    String k = kv[0].trim();
                    String v = kv[1].trim();
                    if ("t".equals(k)) timestamp = v;
                    if ("v1".equalsIgnoreCase(k)) receivedSig = v.toLowerCase(Locale.ROOT);
                }
            }
            if (timestamp == null || receivedSig == null || receivedSig.isBlank()) {
                return false;
            }

            long eventEpochSeconds = Long.parseLong(timestamp);
            long nowEpochSeconds = Instant.now().getEpochSecond();
            if (Math.abs(nowEpochSeconds - eventEpochSeconds) > MAX_TIMESTAMP_DRIFT_SECONDS) {
                log.warn("Rejected webhook due to expired timestamp: {}", timestamp);
                return false;
            }

            String signedPayload = timestamp + "." + rawBody;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.trim().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal(signedPayload.getBytes(StandardCharsets.UTF_8));

            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }

            return MessageDigest.isEqual(
                    hex.toString().getBytes(StandardCharsets.UTF_8),
                    receivedSig.getBytes(StandardCharsets.UTF_8)
            );
        } catch (Exception e) {
            log.warn("HMAC signature verification failed: {}", e.getMessage());
            return false;
        }
    }

    private PaymentGatewayStrategy resolveStrategy(PaymentProvider provider) {
        if (provider == null) {
            throw new BadRequestException("UNSUPPORTED_PROVIDER", "Payment provider is required");
        }
        PaymentGatewayStrategy strategy = strategyMap.get(provider);
        if (strategy == null) {
            throw new BadRequestException("UNSUPPORTED_PROVIDER", "Unsupported payment provider: " + provider);
        }
        return strategy;
    }

    private PaymentResponse mapToResponse(Payment payment) {
        return PaymentResponse.builder()
                .id(payment.getId())
                .orderId(payment.getOrderId())
                .amount(payment.getAmount())
                .currency(payment.getCurrency())
                .status(payment.getStatus())
                .provider(payment.getProvider())
                .idempotencyKey(payment.getIdempotencyKey())
                .providerTransactionId(payment.getProviderTransactionId())
                .failureReason(payment.getFailureReason())
                .createdAt(payment.getCreatedAt())
                .updatedAt(payment.getUpdatedAt())
                .build();
    }
}
package com.tomatolive.modules.dispatch.service.impl;

import com.tomatolive.common.config.RedisCacheConfig;
import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.exception.ResourceNotFoundException;
import com.tomatolive.modules.dispatch.dto.AcceptOfferResponse;
import com.tomatolive.modules.dispatch.dto.RiderOfferItem;
import com.tomatolive.modules.dispatch.dto.RiderOffersResponse;
import com.tomatolive.modules.dispatch.service.DispatchService;
import com.tomatolive.modules.dispatch.service.RiderLocationRedisService;
import com.tomatolive.modules.order.entity.Order;
import com.tomatolive.modules.order.enums.OrderStatus;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.rider.entity.RiderOffer;
import com.tomatolive.modules.rider.enums.OfferStatus;
import com.tomatolive.modules.rider.repository.RiderOfferRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Core implementation of {@link DispatchService} handling timed rider offer dispatch,
 * cached pending-offer retrieval, and atomic First-Accept-Wins order acceptance.
 *
 * <p>Concurrency and reliability guarantees:
 * <ul>
 *   <li>30-second offer validity window with Redis de-duplication</li>
 *   <li>60-second online rider heartbeat check via {@link RiderLocationRedisService}</li>
 *   <li>Two-layer acceptance guard: Redis SETNX lock + conditional PostgreSQL update</li>
 *   <li>Per-rider active order capacity enforcement with rollback on failure</li>
 *   <li>Asynchronous lifecycle event publishing to Kafka</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class DispatchServiceImpl implements DispatchService {

    // Kafka topic for dispatch lifecycle events (OFFER_CREATED, ORDER_ASSIGNED)
    private static final String DISPATCH_EVENTS_TOPIC = "dispatch-events";

    // Redis key prefixes (aligned with tomato:live: namespace)
    private static final String OFFER_SENT_PREFIX = "tomato:live:dispatch:offered:";
    private static final String RIDER_CAPACITY_PREFIX = "tomato:live:rider:active_orders:";

    // 30-second acceptance timeout and max concurrent active orders per rider
    private static final Duration OFFER_TIMEOUT = Duration.ofSeconds(30);
    private static final int DEFAULT_RIDER_CAPACITY = 2;

    private final RiderOfferRepository riderOfferRepository;
    private final OrderRepository orderRepository;
    private final RiderLocationRedisService riderLocationRedisService;
    private final StringRedisTemplate stringRedisTemplate;
    private final CacheManager cacheManager;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    /**
     * Finds the first eligible nearby rider (online, within capacity, and not already
     * offered this order in the current window), persists a 30-second PENDING offer,
     * evicts the rider's cached offer list, and publishes an {@code OFFER_CREATED} event.
     *
     * @param orderId           unique ID of the READY order to dispatch
     * @param candidateRiderIds ordered list of nearby rider IDs (nearest first)
     */
    @Override
    @Transactional
    public void createOfferForNextRider(UUID orderId, List<UUID> candidateRiderIds) {
        Objects.requireNonNull(orderId, "orderId must not be null");
        if (candidateRiderIds == null || candidateRiderIds.isEmpty()) {
            log.warn("No candidate riders provided for orderId={}", orderId);
            return;
        }

        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + orderId));

        // Skip dispatch if order is already assigned or no longer in READY state
        if (order.getRiderId() != null || order.getStatus() != OrderStatus.READY) {
            log.info("Skipping dispatch for orderId={} (status={}, riderId={})",
                    orderId, order.getStatus(), order.getRiderId());
            return;
        }

        for (UUID riderId : candidateRiderIds) {
            // 1. Skip null IDs or riders whose 60s heartbeat has expired
            if (riderId == null || !riderLocationRedisService.isRiderOnline(riderId)) {
                continue;
            }
            // 2. Skip riders who have already reached maximum concurrent order capacity
            if (!hasRiderCapacity(riderId)) {
                continue;
            }

            // 3. Prevent re-offering the same order to the same rider within the 30s window
            String offeredKey = OFFER_SENT_PREFIX + orderId + ":" + riderId;
            Boolean firstTimeOffer = stringRedisTemplate.opsForValue()
                    .setIfAbsent(offeredKey, "1", OFFER_TIMEOUT);
            if (!Boolean.TRUE.equals(firstTimeOffer)) {
                continue;
            }

            // 4. Double-check DB to avoid creating duplicate PENDING offers
            if (riderOfferRepository.existsByOrderIdAndRiderIdAndStatusAndDeletedFalse(
                    orderId, riderId, OfferStatus.PENDING)) {
                continue;
            }

            // 5. Persist the 30-second timed offer
            Instant expiresAt = Instant.now().plus(OFFER_TIMEOUT);
            RiderOffer offer = RiderOffer.builder()
                    .orderId(orderId)
                    .riderId(riderId)
                    .status(OfferStatus.PENDING)
                    .expiresAt(expiresAt)
                    .build();

            RiderOffer saved = riderOfferRepository.saveAndFlush(offer);

            // Evict cached pending offers for this rider using the exact cache key format
            evictCache(RedisCacheConfig.CACHE_RIDER_ORDERS, "pending:" + riderId);

            publishDispatchEvent("OFFER_CREATED", saved.getId(), orderId, riderId);
            log.info("Created 30s offer {} for orderId={} -> riderId={}", saved.getId(), orderId, riderId);
            return;
        }

        log.warn("No eligible online rider with capacity found for orderId={}", orderId);
    }

    /**
     * Retrieves all active, non-expired pending offers for a rider.
     * Checks Redis {@link CacheManager} first and falls back to PostgreSQL on a cache miss.
     *
     * @param riderId unique identifier of the rider
     * @return wrapper response containing {@code offer_id} and {@code order_id} pairs
     */
    @Override
    @Transactional(readOnly = true)
    public RiderOffersResponse getPendingOffers(UUID riderId) {
        Objects.requireNonNull(riderId, "riderId must not be null");

        Cache cache = cacheManager.getCache(RedisCacheConfig.CACHE_RIDER_ORDERS);
        String cacheKey = "pending:" + riderId;

        // Return cached offers if available
        if (cache != null) {
            RiderOffersResponse cached = cache.get(cacheKey, RiderOffersResponse.class);
            if (cached != null) {
                return cached;
            }
        }

        // Cache miss: query active PENDING offers that have not yet expired
        List<RiderOffer> activeOffers = riderOfferRepository
                .findByRiderIdAndStatusAndExpiresAtAfterAndDeletedFalse(
                        riderId, OfferStatus.PENDING, Instant.now());

        List<RiderOfferItem> items = activeOffers.stream()
                .map(offer -> new RiderOfferItem(offer.getId(), offer.getOrderId()))
                .toList();

        RiderOffersResponse response = new RiderOffersResponse(items);
        if (cache != null) {
            cache.put(cacheKey, response);
        }
        return response;
    }

    /**
     * Atomically accepts a pending dispatch offer using a two-layer concurrency guard:
     * <ol>
     *   <li>Redis distributed lock ({@code SETNX}) keyed by orderId</li>
     *   <li>Conditional PostgreSQL update ensuring zero double assignment</li>
     * </ol>
     * Also enforces rider capacity limits, expires competing offers, evicts affected
     * Redis caches, and publishes an {@code ORDER_ASSIGNED} Kafka event.
     *
     * @param riderId unique identifier of the rider accepting the offer
     * @param offerId unique identifier of the dispatch offer
     * @return confirmation payload with assignment details
     */
    @Override
    @Transactional
    public AcceptOfferResponse acceptOffer(UUID riderId, UUID offerId) {
        Objects.requireNonNull(riderId, "riderId must not be null");
        Objects.requireNonNull(offerId, "offerId must not be null");

        // 1. Verify offer exists and belongs to the requesting rider
        RiderOffer offer = riderOfferRepository.findByIdAndRiderIdAndDeletedFalse(offerId, riderId)
                .orElseThrow(() -> new ResourceNotFoundException("Offer not found for rider: " + offerId));

        if (offer.getStatus() != OfferStatus.PENDING) {
            throw new ConflictException("OFFER_NOT_PENDING", "Offer is no longer pending: " + offer.getStatus());
        }

        // 2. Enforce 30-second offer expiry window
        if (offer.getExpiresAt().isBefore(Instant.now())) {
            offer.setStatus(OfferStatus.EXPIRED);
            riderOfferRepository.save(offer);
            evictCache(RedisCacheConfig.CACHE_RIDER_ORDERS, "pending:" + riderId);
            throw new ConflictException("OFFER_EXPIRED", "Offer has expired after 30s window");
        }

        UUID orderId = offer.getOrderId();

        // 3. Layer 1: Acquire short-lived Redis SETNX lock for this order
        if (!riderLocationRedisService.tryLockOrderForAccept(orderId, riderId)) {
            throw new ConflictException("ORDER_LOCKED", "Order is currently being accepted by another rider");
        }

        // 4. Atomically reserve a capacity slot for the rider in Redis
        String capacityKey = RIDER_CAPACITY_PREFIX + riderId;
        Long activeCount = stringRedisTemplate.opsForValue().increment(capacityKey);
        if (activeCount != null && activeCount > DEFAULT_RIDER_CAPACITY) {
            stringRedisTemplate.opsForValue().decrement(capacityKey);
            riderLocationRedisService.releaseOrderLock(orderId, riderId);
            throw new ConflictException("RIDER_CAPACITY_FULL", "Rider reached maximum active order capacity");
        }

        try {
            // 5. Layer 2: Conditional atomic DB update (WHERE rider_id IS NULL AND status = READY)
            int updatedRows = orderRepository.assignRiderIfSearching(
                    orderId, riderId, OrderStatus.READY, OrderStatus.PICKED_UP);

            if (updatedRows == 0) {
                throw new ConflictException("ORDER_ALREADY_ASSIGNED", "Order was already assigned to another rider");
            }

            // 6. Mark winning offer as ACCEPTED and expire any competing PENDING offers
            offer.setStatus(OfferStatus.ACCEPTED);
            riderOfferRepository.save(offer);
            riderOfferRepository.expireOtherOffersForOrder(orderId, offer.getId());

            // 7. Evict stale rider offer and order caches
            evictCache(RedisCacheConfig.CACHE_RIDER_ORDERS, "pending:" + riderId);
            evictCache(RedisCacheConfig.CACHE_ORDERS, orderId.toString());
            evictCache(RedisCacheConfig.CACHE_ORDER_STATUS, orderId.toString());

            Instant assignedAt = Instant.now();
            publishDispatchEvent("ORDER_ASSIGNED", offerId, orderId, riderId);

            return new AcceptOfferResponse(
                    offerId,
                    orderId,
                    riderId,
                    OfferStatus.ACCEPTED.name(),
                    assignedAt
            );
        } catch (RuntimeException ex) {
            // Roll back reserved capacity slot if DB assignment or offer update fails
            stringRedisTemplate.opsForValue().decrement(capacityKey);
            throw ex;
        } finally {
            // Always release the distributed lock owned by this rider
            riderLocationRedisService.releaseOrderLock(orderId, riderId);
        }
    }

    /**
     * Checks whether the rider currently has capacity to take another active order.
     */
    private boolean hasRiderCapacity(UUID riderId) {
        String value = stringRedisTemplate.opsForValue().get(RIDER_CAPACITY_PREFIX + riderId);
        if (value == null) {
            return true;
        }
        try {
            return Integer.parseInt(value) < DEFAULT_RIDER_CAPACITY;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    /**
     * Evicts a single key from the named Spring {@link Cache} if configured.
     */
    private void evictCache(String cacheName, String key) {
        Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.evict(key);
        }
    }

    /**
     * Publishes a dispatch lifecycle event to Kafka keyed by {@code orderId}
     * to preserve per-order event ordering.
     */
    private void publishDispatchEvent(String eventType, UUID offerId, UUID orderId, UUID riderId) {
        kafkaTemplate.send(
                DISPATCH_EVENTS_TOPIC,
                orderId.toString(),
                Map.of(
                        "eventType", eventType,
                        "offerId", offerId.toString(),
                        "orderId", orderId.toString(),
                        "riderId", riderId.toString(),
                        "timestamp", Instant.now().toString()
                )
        );
    }
}
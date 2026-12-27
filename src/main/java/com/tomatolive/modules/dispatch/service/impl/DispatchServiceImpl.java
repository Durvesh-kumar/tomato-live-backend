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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class DispatchServiceImpl implements DispatchService {

    private static final String DISPATCH_EVENTS_TOPIC = "dispatch-events";
    private static final String OFFER_SENT_PREFIX = "tomato:live:dispatch:offered:";
    private static final String RIDER_CAPACITY_PREFIX = "tomato:live:rider:active_orders:";
    private static final Duration OFFER_TIMEOUT = Duration.ofSeconds(30);
    private static final int DEFAULT_RIDER_CAPACITY = 2;

    private final RiderOfferRepository riderOfferRepository;
    private final OrderRepository orderRepository;
    private final RiderLocationRedisService riderLocationRedisService;
    private final StringRedisTemplate stringRedisTemplate;
    private final CacheManager cacheManager;
    private final KafkaTemplate<String, Object> kafkaTemplate;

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

        if (order.getRiderId() != null || order.getStatus() != OrderStatus.READY) {
            log.info("Skipping dispatch for orderId={} (status={}, riderId={})",
                    orderId, order.getStatus(), order.getRiderId());
            return;
        }

        for (UUID riderId : candidateRiderIds) {
            if (riderId == null || !riderLocationRedisService.isRiderOnline(riderId)) {
                continue;
            }
            if (!hasRiderCapacity(riderId)) {
                continue;
            }

            String offeredKey = OFFER_SENT_PREFIX + orderId + ":" + riderId;
            Boolean firstTimeOffer = stringRedisTemplate.opsForValue()
                    .setIfAbsent(offeredKey, "1", OFFER_TIMEOUT);
            if (!Boolean.TRUE.equals(firstTimeOffer)) {
                continue;
            }

            if (riderOfferRepository.existsByOrderIdAndRiderIdAndStatusAndDeletedFalse(
                    orderId, riderId, OfferStatus.PENDING)) {
                continue;
            }

            Instant expiresAt = Instant.now().plus(OFFER_TIMEOUT);
            RiderOffer offer = RiderOffer.builder()
                    .orderId(orderId)
                    .riderId(riderId)
                    .status(OfferStatus.PENDING)
                    .expiresAt(expiresAt)
                    .build();

            RiderOffer saved = riderOfferRepository.saveAndFlush(offer);
            evictCache(RedisCacheConfig.CACHE_RIDER_ORDERS, "pending:" + riderId);
            publishDispatchEvent("OFFER_CREATED", saved.getId(), orderId, riderId);
            log.info("Created 30s offer {} for orderId={} -> riderId={}", saved.getId(), orderId, riderId);
            return;
        }

        log.warn("No eligible online rider with capacity found for orderId={}", orderId);
    }

    @Override
    @Transactional(readOnly = true)
    public RiderOffersResponse getPendingOffers(UUID riderId) {
        Objects.requireNonNull(riderId, "riderId must not be null");

        Cache cache = cacheManager.getCache(RedisCacheConfig.CACHE_RIDER_ORDERS);
        String cacheKey = "pending:" + riderId;

        if (cache != null) {
            RiderOffersResponse cached = cache.get(cacheKey, RiderOffersResponse.class);
            if (cached != null) {
                return cached;
            }
        }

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

    @Override
    @Transactional
    public AcceptOfferResponse acceptOffer(UUID riderId, UUID offerId) {
        Objects.requireNonNull(riderId, "riderId must not be null");
        Objects.requireNonNull(offerId, "offerId must not be null");

        RiderOffer offer = riderOfferRepository.findByIdAndRiderIdAndDeletedFalse(offerId, riderId)
                .orElseThrow(() -> new ResourceNotFoundException("Offer not found for rider: " + offerId));

        if (offer.getStatus() != OfferStatus.PENDING) {
            throw new ConflictException("OFFER_NOT_PENDING", "Offer is no longer pending: " + offer.getStatus());
        }

        if (offer.getExpiresAt().isBefore(Instant.now())) {
            offer.setStatus(OfferStatus.EXPIRED);
            riderOfferRepository.save(offer);
            evictCache(RedisCacheConfig.CACHE_RIDER_ORDERS, "pending:" + riderId);
            throw new ConflictException("OFFER_EXPIRED", "Offer has expired after 30s window");
        }

        UUID orderId = offer.getOrderId();

        if (!riderLocationRedisService.tryLockOrderForAccept(orderId, riderId)) {
            throw new ConflictException("ORDER_LOCKED", "Order is currently being accepted by another rider");
        }

        String capacityKey = RIDER_CAPACITY_PREFIX + riderId;
        Long activeCount = stringRedisTemplate.opsForValue().increment(capacityKey);
        if (activeCount != null && activeCount > DEFAULT_RIDER_CAPACITY) {
            stringRedisTemplate.opsForValue().decrement(capacityKey);
            riderLocationRedisService.releaseOrderLock(orderId, riderId);
            throw new ConflictException("RIDER_CAPACITY_FULL", "Rider reached maximum active order capacity");
        }

        try {
            // Keep status READY while assigning riderId so READY -> PICKED_UP -> DELIVERED stays legal
            int updatedRows = orderRepository.assignRiderIfSearching(
                    orderId, riderId, OrderStatus.READY, OrderStatus.READY);

            if (updatedRows == 0) {
                throw new ConflictException("ORDER_ALREADY_ASSIGNED", "Order was already assigned to another rider");
            }

            offer.setStatus(OfferStatus.ACCEPTED);
            riderOfferRepository.save(offer);
            riderOfferRepository.expireOtherOffersForOrder(orderId, offer.getId());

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
            stringRedisTemplate.opsForValue().decrement(capacityKey);
            throw ex;
        } finally {
            riderLocationRedisService.releaseOrderLock(orderId, riderId);
        }
    }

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

    private void evictCache(String cacheName, String key) {
        Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.evict(key);
        }
    }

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
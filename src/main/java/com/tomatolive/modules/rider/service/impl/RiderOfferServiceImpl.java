package com.tomatolive.modules.rider.service.impl;

import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.exception.ResourceNotFoundException;
import com.tomatolive.modules.rider.dto.AcceptOfferResponse;
import com.tomatolive.modules.rider.dto.RiderOfferRequest;
import com.tomatolive.modules.rider.dto.RiderOfferResponse;
import com.tomatolive.modules.rider.dto.RiderOffersResponse;
import com.tomatolive.modules.rider.entity.RiderOffer;
import com.tomatolive.modules.rider.enums.OfferStatus;
import com.tomatolive.modules.rider.repository.RiderOfferRepository;
import com.tomatolive.modules.rider.service.RiderOfferService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Default implementation of {@link RiderOfferService} combining Spring CacheManager
 * (@Cacheable / @CacheEvict) for fast reads with Redis distributed locks for safe concurrent dispatch.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RiderOfferServiceImpl implements RiderOfferService {

    private static final String CACHE_OFFER_BY_ID = "rider_offer_by_id";
    private static final String CACHE_RIDER_OFFERS_CONTRACT = "rider_offers_contract";
    private static final String CACHE_RIDER_OFFERS_DETAILED = "rider_offers_detailed";

    private static final String ORDER_ASSIGN_LOCK_PREFIX = "lock:order:assign:";
    private static final String ORDER_ASSIGNED_PREFIX = "order:assigned:";
    private static final Duration LOCK_TTL = Duration.ofSeconds(5);

    private final RiderOfferRepository riderOfferRepository;
    private final StringRedisTemplate redisTemplate;

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(value = CACHE_RIDER_OFFERS_CONTRACT, key = "#request.riderId"),
            @CacheEvict(value = CACHE_RIDER_OFFERS_DETAILED, key = "#request.riderId")
    })
    public RiderOfferResponse createOffer(RiderOfferRequest request) {
        boolean alreadyPending = riderOfferRepository
                .existsByOrderIdAndRiderIdAndStatusAndDeletedFalse(
                        request.orderId(), request.riderId(), OfferStatus.PENDING);

        if (alreadyPending) {
            throw new ConflictException(
                    "OFFER_ALREADY_EXISTS",
                    "A pending offer already exists for this order and rider"
            );
        }

        RiderOffer offer = RiderOffer.builder()
                .orderId(request.orderId())
                .riderId(request.riderId())
                .status(OfferStatus.PENDING)
                .expiresAt(request.expiresAt() != null
                        ? request.expiresAt()
                        : Instant.now().plusSeconds(30))
                .build();

        RiderOffer saved = riderOfferRepository.saveAndFlush(offer);
        log.info("Created offer {} for order {} -> rider {}", saved.getId(), saved.getOrderId(), saved.getRiderId());
        return RiderOfferResponse.fromEntity(saved);
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = CACHE_OFFER_BY_ID, key = "#offerId")
    public RiderOfferResponse getOfferById(UUID offerId) {
        RiderOffer offer = riderOfferRepository.findByIdAndDeletedFalse(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Rider offer not found: " + offerId));
        return RiderOfferResponse.fromEntity(offer);
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = CACHE_RIDER_OFFERS_CONTRACT, key = "#riderId")
    public RiderOffersResponse getActiveOffersContract(UUID riderId) {
        List<RiderOffer> activeOffers = riderOfferRepository
                .findByRiderIdAndStatusAndExpiresAtAfterAndDeletedFalse(
                        riderId, OfferStatus.PENDING, Instant.now());

        List<RiderOffersResponse.RiderOfferItem> items = activeOffers.stream()
                .map(o -> RiderOffersResponse.RiderOfferItem.builder()
                        .offerId(o.getId())
                        .orderId(o.getOrderId())
                        .build())
                .toList();

        return RiderOffersResponse.builder()
                .offers(items)
                .build();
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(value = CACHE_RIDER_OFFERS_DETAILED, key = "#riderId")
    public List<RiderOfferResponse> getDetailedOffersForRider(UUID riderId) {
        return riderOfferRepository
                .findByRiderIdAndStatusAndExpiresAtAfterAndDeletedFalse(
                        riderId, OfferStatus.PENDING, Instant.now())
                .stream()
                .map(RiderOfferResponse::fromEntity)
                .toList();
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(value = CACHE_OFFER_BY_ID, key = "#offerId"),
            @CacheEvict(value = CACHE_RIDER_OFFERS_CONTRACT, allEntries = true),
            @CacheEvict(value = CACHE_RIDER_OFFERS_DETAILED, allEntries = true)
    })
    public AcceptOfferResponse acceptOffer(UUID riderId, UUID offerId) {
        RiderOffer offer = riderOfferRepository.findByIdAndRiderIdAndDeletedFalse(offerId, riderId)
                .orElseThrow(() -> new ResourceNotFoundException("Offer not found for rider: " + offerId));

        if (offer.getStatus() != OfferStatus.PENDING) {
            throw new ConflictException("Offer is no longer pending: " + offer.getStatus());
        }

        if (offer.getExpiresAt().isBefore(Instant.now())) {
            offer.setStatus(OfferStatus.EXPIRED);
            riderOfferRepository.save(offer);
            throw new ConflictException("Offer has expired");
        }

        UUID orderId = offer.getOrderId();
        String lockKey = ORDER_ASSIGN_LOCK_PREFIX + orderId;
        String lockValue = riderId.toString();

        // Atomic Redis SETNX lock to prevent double assignment under parallel requests
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(lockKey, lockValue, LOCK_TTL);
        if (!Boolean.TRUE.equals(acquired)) {
            throw new ConflictException(
                    "ORDER_ASSIGNMENT_IN_PROGRESS",
                    "Order is currently being assigned to another rider"
            );
        }

        try {
            String existingRider = redisTemplate.opsForValue().get(ORDER_ASSIGNED_PREFIX + orderId);
            if (existingRider != null) {
                throw new ConflictException(
                        "ORDER_ASSIGNMENT_IN_PROGRESS",
                        "Order is currently being assigned to another rider"
                );
            }

            offer.setStatus(OfferStatus.ACCEPTED);
            riderOfferRepository.save(offer);
            riderOfferRepository.expireOtherOffersForOrder(orderId, offer.getId());

            redisTemplate.opsForValue().set(ORDER_ASSIGNED_PREFIX + orderId, riderId.toString());

            // TODO: Update Order entity (assign riderId / status) via OrderRepository or OrderService

            log.info("Order {} accepted by rider {} via offer {}", orderId, riderId, offerId);

            return AcceptOfferResponse.builder()
                    .accepted(true)
                    .offerId(offerId)
                    .orderId(orderId)
                    .riderId(riderId)
                    .acceptedAt(Instant.now())
                    .build();
        } finally {
            String currentOwner = redisTemplate.opsForValue().get(lockKey);
            if (lockValue.equals(currentOwner)) {
                redisTemplate.delete(lockKey);
            }
        }
    }

    @Override
    @Transactional
    @Caching(evict = {
            @CacheEvict(value = CACHE_OFFER_BY_ID, key = "#offerId"),
            @CacheEvict(value = CACHE_RIDER_OFFERS_CONTRACT, allEntries = true),
            @CacheEvict(value = CACHE_RIDER_OFFERS_DETAILED, allEntries = true)
    })
    public void softDeleteOffer(UUID offerId) {
        RiderOffer offer = riderOfferRepository.findByIdAndDeletedFalse(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Rider offer not found: " + offerId));

        offer.setDeleted(true);
        riderOfferRepository.save(offer);
        log.info("Soft-deleted rider offer {}", offerId);
    }
}
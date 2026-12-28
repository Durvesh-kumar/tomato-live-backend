package com.tomatolive.modules.dispatch;

import com.tomatolive.common.config.RedisCacheConfig;
import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.exception.ResourceNotFoundException;
import com.tomatolive.modules.dispatch.dto.AcceptOfferResponse;
import com.tomatolive.modules.dispatch.dto.RiderOffersResponse;
import com.tomatolive.modules.dispatch.service.RiderLocationRedisService;
import com.tomatolive.modules.dispatch.service.impl.DispatchServiceImpl;
import com.tomatolive.modules.order.entity.Order;
import com.tomatolive.modules.order.enums.OrderStatus;
import com.tomatolive.modules.order.repository.OrderRepository;
import com.tomatolive.modules.rider.entity.RiderOffer;
import com.tomatolive.modules.rider.enums.OfferStatus;
import com.tomatolive.modules.rider.repository.RiderOfferRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DispatchServiceImplTest {

    @Mock private RiderOfferRepository riderOfferRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private RiderLocationRedisService riderLocationRedisService;
    @Mock private StringRedisTemplate stringRedisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private CacheManager cacheManager;
    @Mock private Cache riderOrdersCache;
    @Mock private Cache ordersCache;
    @Mock private Cache orderStatusCache;
    @Mock private KafkaTemplate<String, Object> kafkaTemplate;

    @InjectMocks
    private DispatchServiceImpl dispatchService;

    private UUID orderId;
    private UUID riderId;
    private UUID offerId;

    @BeforeEach
    void setUp() {
        orderId = UUID.randomUUID();
        riderId = UUID.randomUUID();
        offerId = UUID.randomUUID();

        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(cacheManager.getCache(RedisCacheConfig.CACHE_RIDER_ORDERS)).thenReturn(riderOrdersCache);
        lenient().when(cacheManager.getCache(RedisCacheConfig.CACHE_ORDERS)).thenReturn(ordersCache);
        lenient().when(cacheManager.getCache(RedisCacheConfig.CACHE_ORDER_STATUS)).thenReturn(orderStatusCache);
    }

    @Test
    void createOfferForNextRider_skipsWhenOrderNotReady() {
        Order order = Order.builder()
                .status(OrderStatus.PLACED)
                .riderId(null)
                .build();
        order.setId(orderId);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));

        dispatchService.createOfferForNextRider(orderId, List.of(riderId));

        verify(riderOfferRepository, never()).saveAndFlush(any());
        verify(kafkaTemplate, never()).send(anyString(), anyString(), any());
    }

    @Test
    void createOfferForNextRider_createsOfferForFirstEligibleOnlineRider() {
        Order order = Order.builder()
                .status(OrderStatus.READY)
                .riderId(null)
                .build();
        order.setId(orderId);

        RiderOffer saved = RiderOffer.builder()
                .orderId(orderId)
                .riderId(riderId)
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().plusSeconds(30))
                .build();
        saved.setId(offerId);

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(riderLocationRedisService.isRiderOnline(riderId)).thenReturn(true);
        when(valueOperations.get("tomato:live:rider:active_orders:" + riderId)).thenReturn("0");
        when(valueOperations.setIfAbsent(
                eq("tomato:live:dispatch:offered:" + orderId + ":" + riderId),
                eq("1"),
                eq(Duration.ofSeconds(30))
        )).thenReturn(true);
        when(riderOfferRepository.existsByOrderIdAndRiderIdAndStatusAndDeletedFalse(
                orderId, riderId, OfferStatus.PENDING)).thenReturn(false);
        when(riderOfferRepository.saveAndFlush(any(RiderOffer.class))).thenReturn(saved);

        dispatchService.createOfferForNextRider(orderId, List.of(riderId));

        verify(riderOrdersCache).evict("pending:" + riderId);
        verify(kafkaTemplate).send(eq("dispatch-events"), eq(orderId.toString()), anyMap());
    }

    @Test
    void getPendingOffers_returnsCachedResponseWhenPresent() {
        RiderOffersResponse cached = new RiderOffersResponse(List.of());
        when(riderOrdersCache.get("pending:" + riderId, RiderOffersResponse.class)).thenReturn(cached);

        RiderOffersResponse result = dispatchService.getPendingOffers(riderId);

        assertSame(cached, result);
        verifyNoInteractions(riderOfferRepository);
    }

    @Test
    void acceptOffer_throwsConflictWhenExpiredAndEvictsCache() {
        RiderOffer offer = RiderOffer.builder()
                .orderId(orderId)
                .riderId(riderId)
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().minusSeconds(5))
                .build();
        offer.setId(offerId);

        when(riderOfferRepository.findByIdAndRiderIdAndDeletedFalse(offerId, riderId))
                .thenReturn(Optional.of(offer));

        ConflictException ex = assertThrows(
                ConflictException.class,
                () -> dispatchService.acceptOffer(riderId, offerId)
        );

        assertEquals("OFFER_EXPIRED", ex.getCode());
        assertEquals(OfferStatus.EXPIRED, offer.getStatus());
        verify(riderOfferRepository).save(offer);
        verify(riderOrdersCache).evict("pending:" + riderId);
    }

    @Test
    void acceptOffer_throwsConflictWhenLockNotAcquired() {
        RiderOffer offer = RiderOffer.builder()
                .orderId(orderId)
                .riderId(riderId)
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().plusSeconds(20))
                .build();
        offer.setId(offerId);

        when(riderOfferRepository.findByIdAndRiderIdAndDeletedFalse(offerId, riderId))
                .thenReturn(Optional.of(offer));
        when(riderLocationRedisService.tryLockOrderForAccept(orderId, riderId)).thenReturn(false);

        ConflictException ex = assertThrows(
                ConflictException.class,
                () -> dispatchService.acceptOffer(riderId, offerId)
        );

        assertEquals("ORDER_LOCKED", ex.getCode());
        verify(orderRepository, never()).assignRiderIfSearching(any(), any(), any(), any());
    }

    @Test
    void acceptOffer_rollsBackCapacityAndReleasesLockWhenOrderAlreadyAssigned() {
        RiderOffer offer = RiderOffer.builder()
                .orderId(orderId)
                .riderId(riderId)
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().plusSeconds(20))
                .build();
        offer.setId(offerId);

        String capacityKey = "tomato:live:rider:active_orders:" + riderId;

        when(riderOfferRepository.findByIdAndRiderIdAndDeletedFalse(offerId, riderId))
                .thenReturn(Optional.of(offer));
        when(riderLocationRedisService.tryLockOrderForAccept(orderId, riderId)).thenReturn(true);
        when(valueOperations.increment(capacityKey)).thenReturn(1L);
        when(orderRepository.assignRiderIfSearching(
                orderId, riderId, OrderStatus.READY, OrderStatus.READY)).thenReturn(0);

        ConflictException ex = assertThrows(
                ConflictException.class,
                () -> dispatchService.acceptOffer(riderId, offerId)
        );

        assertEquals("ORDER_ALREADY_ASSIGNED", ex.getCode());
        verify(valueOperations).decrement(capacityKey);
        verify(riderLocationRedisService).releaseOrderLock(orderId, riderId);
    }

    @Test
    void acceptOffer_succeedsAndEvictsCaches() {
        RiderOffer offer = RiderOffer.builder()
                .orderId(orderId)
                .riderId(riderId)
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().plusSeconds(20))
                .build();
        offer.setId(offerId);

        String capacityKey = "tomato:live:rider:active_orders:" + riderId;

        when(riderOfferRepository.findByIdAndRiderIdAndDeletedFalse(offerId, riderId))
                .thenReturn(Optional.of(offer));
        when(riderLocationRedisService.tryLockOrderForAccept(orderId, riderId)).thenReturn(true);
        when(valueOperations.increment(capacityKey)).thenReturn(1L);
        when(orderRepository.assignRiderIfSearching(
                orderId, riderId, OrderStatus.READY, OrderStatus.READY)).thenReturn(1);

        AcceptOfferResponse response = dispatchService.acceptOffer(riderId, offerId);

        assertEquals(offerId, response.offerId());
        assertEquals(orderId, response.orderId());
        assertEquals(riderId, response.riderId());
        assertEquals("ACCEPTED", response.status());
        assertEquals(OfferStatus.ACCEPTED, offer.getStatus());

        verify(riderOfferRepository).expireOtherOffersForOrder(orderId, offerId);
        verify(riderOrdersCache).evict("pending:" + riderId);
        verify(ordersCache).evict(orderId.toString());
        verify(orderStatusCache).evict(orderId.toString());
        verify(kafkaTemplate).send(eq("dispatch-events"), eq(orderId.toString()), anyMap());
        verify(riderLocationRedisService).releaseOrderLock(orderId, riderId);
    }

    @Test
    void acceptOffer_throwsNotFoundWhenMissing() {
        when(riderOfferRepository.findByIdAndRiderIdAndDeletedFalse(offerId, riderId))
                .thenReturn(Optional.empty());

        assertThrows(
                ResourceNotFoundException.class,
                () -> dispatchService.acceptOffer(riderId, offerId)
        );
    }
}
package com.tomatolive.modules.dispatch;

import com.tomatolive.common.exception.ConflictException;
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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DispatchServiceImplTest {

    @Mock private RiderOfferRepository riderOfferRepository;
    @Mock private OrderRepository orderRepository;
    @Mock private RiderLocationRedisService riderLocationRedisService;
    @Mock private StringRedisTemplate stringRedisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;
    @Mock private CacheManager cacheManager;
    @Mock private Cache cache;
    @Mock private KafkaTemplate<String, Object> kafkaTemplate;

    private DispatchServiceImpl dispatchService;

    @BeforeEach
    void setUp() {
        dispatchService = new DispatchServiceImpl(
                riderOfferRepository,
                orderRepository,
                riderLocationRedisService,
                stringRedisTemplate,
                cacheManager,
                kafkaTemplate
        );
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(cacheManager.getCache(anyString())).thenReturn(cache);
    }

    @Test
    @DisplayName("createOfferForNextRider creates 30s PENDING offer for nearest eligible rider")
    void createOfferForNextRider_creates30sOffer() {
        UUID orderId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        Order order = Order.builder().id(orderId).status(OrderStatus.READY).riderId(null).build();

        when(orderRepository.findById(orderId)).thenReturn(Optional.of(order));
        when(riderLocationRedisService.isRiderOnline(riderId)).thenReturn(true);
        when(valueOperations.get("tomato:live:rider:active_orders:" + riderId)).thenReturn("0");
        when(valueOperations.setIfAbsent(
                eq("tomato:live:dispatch:offered:" + orderId + ":" + riderId),
                eq("1"),
                eq(Duration.ofSeconds(30))
        )).thenReturn(true);
        when(riderOfferRepository.existsByOrderIdAndRiderIdAndStatusAndDeletedFalse(
                orderId, riderId, OfferStatus.PENDING))
                .thenReturn(false);

        RiderOffer saved = RiderOffer.builder()
                .id(UUID.randomUUID())
                .orderId(orderId)
                .riderId(riderId)
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().plusSeconds(30))
                .build();
        when(riderOfferRepository.saveAndFlush(any(RiderOffer.class))).thenReturn(saved);

        dispatchService.createOfferForNextRider(orderId, List.of(riderId));

        verify(riderOfferRepository).saveAndFlush(any(RiderOffer.class));
        verify(cache).evict("pending:" + riderId);
        verify(kafkaTemplate).send(eq("dispatch-events"), eq(orderId.toString()), anyMap());
    }

    @Test
    @DisplayName("getPendingOffers returns cached response or queries DB on miss")
    void getPendingOffers_queriesDbOnCacheMiss() {
        UUID riderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();

        when(cache.get("pending:" + riderId, RiderOffersResponse.class)).thenReturn(null);
        when(riderOfferRepository.findByRiderIdAndStatusAndExpiresAtAfterAndDeletedFalse(
                eq(riderId), eq(OfferStatus.PENDING), any(Instant.class)))
                .thenReturn(List.of(RiderOffer.builder().id(offerId).orderId(orderId).build()));

        RiderOffersResponse response = dispatchService.getPendingOffers(riderId);

        assertThat(response.offers()).hasSize(1);
        assertThat(response.offers().get(0).offerId()).isEqualTo(offerId);
        assertThat(response.offers().get(0).orderId()).isEqualTo(orderId);
        verify(cache).put(eq("pending:" + riderId), eq(response));
    }

    @Test
    @DisplayName("acceptOffer rejects expired offer after 30s with 409 Conflict")
    void acceptOffer_expiredOffer_throwsConflict() {
        UUID riderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        RiderOffer expiredOffer = RiderOffer.builder()
                .id(offerId)
                .riderId(riderId)
                .orderId(UUID.randomUUID())
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().minusSeconds(5))
                .build();

        when(riderOfferRepository.findByIdAndRiderIdAndDeletedFalse(offerId, riderId))
                .thenReturn(Optional.of(expiredOffer));

        assertThatThrownBy(() -> dispatchService.acceptOffer(riderId, offerId))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("expired");

        assertThat(expiredOffer.getStatus()).isEqualTo(OfferStatus.EXPIRED);
        verify(riderOfferRepository).save(expiredOffer);
    }

    @Test
    @DisplayName("acceptOffer atomically assigns order and expires competing offers")
    void acceptOffer_validOffer_assignsAtomically() {
        UUID riderId = UUID.randomUUID();
        UUID offerId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        RiderOffer offer = RiderOffer.builder()
                .id(offerId)
                .riderId(riderId)
                .orderId(orderId)
                .status(OfferStatus.PENDING)
                .expiresAt(Instant.now().plusSeconds(20))
                .build();

        when(riderOfferRepository.findByIdAndRiderIdAndDeletedFalse(offerId, riderId))
                .thenReturn(Optional.of(offer));
        when(riderLocationRedisService.tryLockOrderForAccept(orderId, riderId)).thenReturn(true);
        when(valueOperations.increment("tomato:live:rider:active_orders:" + riderId)).thenReturn(1L);
        // Fixed: matches DispatchServiceImpl passing (OrderStatus.READY, OrderStatus.READY)
        when(orderRepository.assignRiderIfSearching(orderId, riderId, OrderStatus.READY, OrderStatus.READY))
                .thenReturn(1);

        AcceptOfferResponse response = dispatchService.acceptOffer(riderId, offerId);

        assertThat(response.status()).isEqualTo("ACCEPTED");
        assertThat(response.orderId()).isEqualTo(orderId);
        verify(riderOfferRepository).expireOtherOffersForOrder(orderId, offerId);
        verify(riderLocationRedisService).releaseOrderLock(orderId, riderId);
    }
}
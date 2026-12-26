package com.tomatolive.modules.dispatch;

import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.tomatolive.modules.dispatch.kafka.DispatchKafkaConsumer;
import com.tomatolive.modules.dispatch.kafka.OrderReadyEvent;
import com.tomatolive.modules.dispatch.service.DispatchService;
import com.tomatolive.modules.dispatch.service.RiderLocationRedisService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DispatchKafkaConsumerTest {

    @Mock
    private RiderLocationRedisService riderLocationRedisService;

    @Mock
    private DispatchService dispatchService;

    @InjectMocks
    private DispatchKafkaConsumer consumer;

    @Test
    @DisplayName("handleOrderReady - finds nearby online riders and creates offer for next rider")
    void handleOrderReady_whenRidersAvailable_callsDispatchService() {
        UUID orderId = UUID.randomUUID();
        List<UUID> riders = List.of(UUID.randomUUID(), UUID.randomUUID());
        OrderReadyEvent event = new OrderReadyEvent(
                orderId,
                28.5355,
                77.3910,
                Instant.now()
        );

        when(riderLocationRedisService.findNearbyRiders(28.5355, 77.3910, 5.0, 100))
                .thenReturn(riders);

        consumer.handleOrderReady(event);

        verify(dispatchService, times(1)).createOfferForNextRider(orderId, riders);
    }

    @Test
    @DisplayName("handleOrderReady - when no nearby riders exist, skips dispatchService")
    void handleOrderReady_whenNoRiders_doesNotCallDispatchService() {
        UUID orderId = UUID.randomUUID();
        OrderReadyEvent event = new OrderReadyEvent(
                orderId,
                28.5355,
                77.3910,
                Instant.now()
        );

        when(riderLocationRedisService.findNearbyRiders(anyDouble(), anyDouble(), anyDouble(), anyInt()))
                .thenReturn(List.of());

        consumer.handleOrderReady(event);

        verify(dispatchService, never()).createOfferForNextRider(eq(orderId), org.mockito.ArgumentMatchers.anyList());
        verifyNoInteractions(dispatchService);
    }
}
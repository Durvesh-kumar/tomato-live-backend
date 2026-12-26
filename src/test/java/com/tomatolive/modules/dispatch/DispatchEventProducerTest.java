package com.tomatolive.modules.dispatch;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import com.tomatolive.modules.dispatch.kafka.DispatchEventProducer;
import com.tomatolive.modules.dispatch.kafka.OrderReadyEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;

@ExtendWith(MockitoExtension.class)
class DispatchEventProducerTest {

    @Mock
    private KafkaTemplate<String, OrderReadyEvent> kafkaTemplate;

    @InjectMocks
    private DispatchEventProducer producer;

    @Test
    @DisplayName("publishOrderReady - sends OrderReadyEvent keyed by orderId to order-ready-dispatch")
    void publishOrderReady_publishesToExpectedTopicAndKey() {
        UUID orderId = UUID.randomUUID();
        OrderReadyEvent event = new OrderReadyEvent(
                orderId,
                28.5355,
                77.3910,
                Instant.parse("2026-12-25T10:00:00Z")
        );

        when(kafkaTemplate.send(
                eq(DispatchEventProducer.ORDER_READY_TOPIC),
                eq(orderId.toString()),
                eq(event)
        )).thenReturn(new CompletableFuture<>());

        producer.publishOrderReady(event);

        verify(kafkaTemplate, times(1)).send(
                DispatchEventProducer.ORDER_READY_TOPIC,
                orderId.toString(),
                event
        );
    }
}
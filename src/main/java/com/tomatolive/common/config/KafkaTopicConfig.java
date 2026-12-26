package com.tomatolive.common.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
@ConditionalOnProperty(
        prefix = "app.kafka.admin",
        name = "auto-create-topics",
        havingValue = "true",
        matchIfMissing = false
)
public class KafkaTopicConfig {

    public static final String NOTIFICATION_TOPIC = "notification-topic";
    public static final String NOTIFICATION_DLT = "notification-topic-dlt";
    public static final String ORDER_READY_DISPATCH_TOPIC = "order-ready-dispatch";
    public static final String RIDER_LOCATION_UPDATES_TOPIC = "rider-location-updates";
    public static final String DISPATCH_EVENTS_TOPIC = "dispatch-events";
    public static final String PAYMENT_EVENTS_TOPIC = "payment-events";

    @Value("${app.kafka.topic.partitions:3}")
    private int partitions;

    @Value("${app.kafka.topic.replicas:1}")
    private int replicas;

    @Bean
    public NewTopic notificationTopic() {
        return TopicBuilder.name(NOTIFICATION_TOPIC)
                .partitions(partitions)
                .replicas(replicas)
                .build();
    }

    @Bean
    public NewTopic notificationDltTopic() {
        return TopicBuilder.name(NOTIFICATION_DLT)
                .partitions(1)
                .replicas(replicas)
                .build();
    }

    @Bean
    public NewTopic orderReadyDispatchTopic() {
        return TopicBuilder.name(ORDER_READY_DISPATCH_TOPIC)
                .partitions(partitions)
                .replicas(replicas)
                .build();
    }

    @Bean
    public NewTopic riderLocationUpdatesTopic() {
        return TopicBuilder.name(RIDER_LOCATION_UPDATES_TOPIC)
                .partitions(partitions)
                .replicas(replicas)
                .build();
    }

    @Bean
    public NewTopic dispatchEventsTopic() {
        return TopicBuilder.name(DISPATCH_EVENTS_TOPIC)
                .partitions(partitions)
                .replicas(replicas)
                .build();
    }

    @Bean
    public NewTopic paymentEventsTopic() {
        return TopicBuilder.name(PAYMENT_EVENTS_TOPIC)
                .partitions(partitions)
                .replicas(replicas)
                .build();
    }
}
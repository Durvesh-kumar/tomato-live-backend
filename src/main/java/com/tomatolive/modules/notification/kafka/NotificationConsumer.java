package com.tomatolive.modules.notification.kafka;


import com.tomatolive.common.config.KafkaTopicConfig;
import com.tomatolive.common.dto.NotificationEvent;
import com.tomatolive.modules.notification.channel.email.EmailStrategyResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.BackOff;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationConsumer {

    private final EmailStrategyResolver emailStrategyResolver;

    @RetryableTopic(
            attempts = "3",
            backOff = @BackOff(delay = 2000, multiplier = 2.0),
            dltTopicSuffix = "-dlt"
    )
    @KafkaListener(
            topics = KafkaTopicConfig.NOTIFICATION_TOPIC,
            groupId = "tomato-live-notification-group"
    )
    public void consume(NotificationEvent event) {
        log.debug("Consumed notification [id={}, source={}, type={}, channel={}, recipient={}]",
                event.eventId(),
                event.sourceModule(),
                event.eventType(),
                event.channel(),
                event.recipient());

        try {
            switch (event.channel().toUpperCase()) {
                case "EMAIL" -> {
                    log.info(
                            "Processing email notification for recipient={}",
                            event.recipient()
                    );

                    emailStrategyResolver.resolveAndSend(event);
                }
                case "SMS" -> {
                    log.info(
                            "Processing sms notification for recipient={}",
                            event.recipient()
                    );
                }
                case "PUSH" -> {

                }
                default -> throw new IllegalArgumentException("Unsupported notification channel: " + event.channel());
            }
        } catch (Exception ex) {
            log.error("Failed to deliver notification [eventId={}, recipient={}]: {}",
                    event.eventId(), event.recipient(), ex.getMessage(), ex);
            throw ex;
        }
    }
}

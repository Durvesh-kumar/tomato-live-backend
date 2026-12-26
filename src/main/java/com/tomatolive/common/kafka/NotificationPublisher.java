package com.tomatolive.common.kafka;

import com.tomatolive.common.config.KafkaTopicConfig;
import com.tomatolive.common.dto.NotificationEvent;
import com.tomatolive.common.enums.DomainModule;
import com.tomatolive.common.enums.NotificationEventType;
import com.tomatolive.common.enums.NotificationTemplateType;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationPublisher {

    private final KafkaTemplate<String, NotificationEvent> kafkaTemplate;
    private final Validator validator;

    public void publish(NotificationEvent event) {
        validateEvent(event);

        kafkaTemplate.send(KafkaTopicConfig.NOTIFICATION_TOPIC, event.recipient(), event)
                .whenComplete((result, ex) -> {
                    if (ex == null) {
                        log.debug("Notification published [topic={}, type={}, recipient={}]",
                                KafkaTopicConfig.NOTIFICATION_TOPIC, event.eventType(), event.recipient());
                    } else {
                        log.error("Failed to publish notification [type={}, recipient={}]: {}",
                                event.eventType(), event.recipient(), ex.getMessage(), ex);
                    }
                });
    }

    private void validateEvent(NotificationEvent event) {
        var violations = validator.validate(event);
        if (!violations.isEmpty()) {
            throw new IllegalArgumentException("Invalid NotificationEventDto: " + violations);
        }
    }
}
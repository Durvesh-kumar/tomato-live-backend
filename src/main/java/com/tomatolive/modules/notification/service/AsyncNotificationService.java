package com.tomatolive.modules.notification.service;

import com.tomatolive.modules.notification.channel.email.EmailStrategyResolver;
import com.tomatolive.common.dto.NotificationEvent;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@AllArgsConstructor
public class AsyncNotificationService implements NotificationService {

    private static final int MAX_RETRIES = 3;
    private static final long INITIAL_DELAY_MS = 1000L; // 1 second
    private final EmailStrategyResolver emailStrategyResolver;

    @Override
    @Async
    public void sendOtp(NotificationEvent event) {
        long delayMs = INITIAL_DELAY_MS;

        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            try {
                // Route OTP delivery based on the selected channel
                log.info(
                        "Received notification eventId={} module={} recipient={} otp={} channel={} template={}",
                        event.eventId(),
                        event.sourceModule(),
                        event.recipient(),
                        event.payload(),
                        event.channel(),
                        event.templateName()
                );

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

                log.info("OTP delivered via {} to {} on attempt {}/{}",
                        event.channel(), event.recipient(), attempt, MAX_RETRIES);
                return;

            } catch (IllegalArgumentException ex) {
                // Do not retry for invalid/unsupported channel
                log.error("Invalid channel for OTP delivery: {}", event.channel(), ex);
                return;

            } catch (Exception ex) {
                log.warn("Failed to send OTP via {} to {} (attempt {}/{}): {}",
                        event.channel(), event.recipient(), attempt, MAX_RETRIES, ex.getMessage());

                if (attempt == MAX_RETRIES) {
                    log.error("All {} retry attempts exhausted for {} delivery to {}",
                            MAX_RETRIES, event.channel(), event.recipient(), ex);
                    return;
                }

                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    log.error("OTP retry sleep interrupted for {}", event.recipient());
                    return;
                }
                delayMs *= 2;
            }
        }
    }
}
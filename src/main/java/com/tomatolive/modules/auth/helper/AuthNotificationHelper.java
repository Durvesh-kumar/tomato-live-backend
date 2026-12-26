package com.tomatolive.modules.auth.helper;
import com.tomatolive.common.enums.DomainModule;
import com.tomatolive.common.enums.NotificationEventType;
import com.tomatolive.common.enums.NotificationTemplateType;
import com.tomatolive.common.dto.NotificationEvent;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class AuthNotificationHelper {

    private static final int DEFAULT_OTP_TTL_MINUTES = 5;

    public static NotificationEvent buildOtpEvent(
            String recipient,
            String name,
            String requestTrackerId,
            String channel
    ) {
        Map<String, Object> payload = new HashMap<>();

        // Add expiry to payload
        payload.put("ttlMinutes", DEFAULT_OTP_TTL_MINUTES);

        return NotificationEvent.builder()
                .eventId(UUID.randomUUID().toString())
                .sourceModule(DomainModule.AUTH)
                .eventType(NotificationEventType.OTP_SEND)           // e.g., "OTP_VERIFICATION"
                .recipient(recipient)
                .channel(channel)
                .templateName(NotificationTemplateType.OTP_VERIFICATION)     // e.g., "otp-verification"
                .userName(name)
                .requestTrackerId(requestTrackerId)
                .payload(payload)
                .createdAt(Instant.now().toString())
                .build();
    }
}
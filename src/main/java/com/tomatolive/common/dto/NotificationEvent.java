package com.tomatolive.common.dto;

import com.tomatolive.common.enums.DomainModule;
import com.tomatolive.common.enums.NotificationEventType;
import com.tomatolive.common.enums.NotificationTemplateType;
import lombok.Builder;
import java.time.Instant;
import java.util.Map;

@Builder
public record NotificationEvent(
        String eventId,             // Unique ID for idempotency & tracing (UUID)
        DomainModule sourceModule,        // e.g., "AUTH", "ORDER", "DISPATCH"
        NotificationEventType eventType,           // e.g., "OTP_VERIFICATION", "ORDER_ASSIGNED"
        String recipient,           // Email address or Phone number
        String channel,// EMAIL, SMS, PUSH
        NotificationTemplateType templateName,        // e.g., "otp-verification"
        String userName,            // Optional display name
        String requestTrackerId,    // Optional trace/correlation ID
        Map<String, Object> payload,
        String createdAt
) {}
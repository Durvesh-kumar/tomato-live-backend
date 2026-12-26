package com.tomatolive.common.enums;

public enum NotificationEventType {
    OTP_SEND,           // Single event type for registration, login, or password reset OTPs
    WELCOME_EMAIL,      // (Optional) Welcome email sent after registration
    ORDER_CONFIRMED,    // For future order confirmation notifications
    RIDER_ASSIGNED,     // When a rider is assigned to an order
    ORDER_DELIVERED     // When an order is successfully delivered

}

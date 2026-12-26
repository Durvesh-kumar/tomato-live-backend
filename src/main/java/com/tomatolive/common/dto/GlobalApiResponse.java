package com.tomatolive.common.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tomatolive.common.filter.RequestTrackerFilter;
import lombok.Builder;
import org.slf4j.MDC;

import java.time.Instant;

@Builder
@JsonInclude(JsonInclude.Include.NON_NULL) // Hides 'data' field when it is null
public record GlobalApiResponse<T>(
        boolean success,
        int status,
        String message,
        T data,
        String trackerId,
        Instant timestamp
) {

    // 1. Success WITH data (e.g., Login, Get Profile, Get Order)
    public static <T> GlobalApiResponse<T> success(int status, String message, T data) {
        return GlobalApiResponse.<T>builder()
                .success(true)
                .status(status)
                .message(message)
                .data(data)
                .trackerId(MDC.get(RequestTrackerFilter.MDC_KEY))
                .timestamp(Instant.now())
                .build();
    }

    // 2. Success WITHOUT data (e.g., Register, Send OTP, Delete, Logout)
    public static GlobalApiResponse<Void> success(int status, String message) {
        return GlobalApiResponse.<Void>builder()
                .success(true)
                .status(status)
                .message(message)
                .trackerId(MDC.get(RequestTrackerFilter.MDC_KEY))
                .timestamp(Instant.now())
                .build();
    }
}
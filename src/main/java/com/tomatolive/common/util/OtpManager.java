package com.tomatolive.common.util;

import com.tomatolive.common.dto.NotificationEvent;
import com.tomatolive.common.exception.BadRequestException;
import com.tomatolive.common.kafka.NotificationPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;

import com.tomatolive.common.config.RedisCacheConfig;
import org.springframework.cache.Cache;

@Slf4j
@Component
@RequiredArgsConstructor
public class OtpManager {

    private static final int MAX_SEND_LIMIT = 5;        // Max 5 OTPs per 15 minutes
    private static final int MAX_VERIFY_ATTEMPTS = 5;   // Max 5 wrong guesses per OTP

    private final CacheManager cacheManager;
    private final NotificationPublisher notificationPublisher;
    private static final SecureRandom random = new SecureRandom();

    /**
     * Generates a 6-digit OTP and manages cooldown, send limit, and TTL via RedisCacheManager.
     */
    public Integer generateAndSend(NotificationEvent event) {
        String key = normalizeKey(event.recipient());

        // 1. Check 60s resend cooldown
        Cache cooldownCache = getRequiredCache(RedisCacheConfig.CACHE_OTP_COOLDOWN);
        if (cooldownCache.get(key) != null) {
            throw new BadRequestException("OTP_COOLDOWN", "Please wait 60 seconds before requesting a new OTP.");
        }

        // 2. Check max send limit (5 times in 15 minutes)
        Cache sendCountCache = getRequiredCache(RedisCacheConfig.CACHE_OTP_SEND_COUNT);
        Integer currentCount = sendCountCache.get(key, Integer.class);
        int nextCount = (currentCount == null) ? 1 : currentCount + 1;

        if (nextCount > MAX_SEND_LIMIT) {
            throw new BadRequestException(
                    "OTP_LIMIT_EXCEEDED",
                    "Maximum OTP limit (" + MAX_SEND_LIMIT + ") reached. Please try again after 15 minutes."
            );
        }

        // 3. Generate OTP and store via RedisCacheManager (5m TTL)
        String otp = String.valueOf(100000 + random.nextInt(900000));
        event.payload().put("message", otp);

        getRequiredCache(RedisCacheConfig.CACHE_OTP).put(key, otp);
        cooldownCache.put(key, "1");
        sendCountCache.put(key, nextCount);

        // Reset wrong-guess counter whenever a fresh OTP is sent
        getRequiredCache(RedisCacheConfig.CACHE_OTP_VERIFY_ATTEMPTS).evict(key);

        log.info("Active CacheManager={} | OTP saved in cache={} | key={}",
                cacheManager.getClass().getSimpleName(), RedisCacheConfig.CACHE_OTP, key);

        notificationPublisher.publish(event);
        return nextCount;
    }

    /**
     * Verifies the submitted OTP, tracks wrong attempts (max 5),
     * and evicts all OTP-related caches on success.
     */
    public void verify(String identifier, String submittedOtp) {
        if (submittedOtp == null || submittedOtp.trim().isEmpty()) {
            throw new BadRequestException("INVALID_OTP", "OTP cannot be empty.");
        }

        String key = normalizeKey(identifier);
        Cache otpCache = getRequiredCache(RedisCacheConfig.CACHE_OTP);

        String storedOtp = otpCache.get(key, String.class);
        if (storedOtp == null) {
            log.warn("OTP not found or expired in cache={} | key={}", RedisCacheConfig.CACHE_OTP, key);
            throw new BadRequestException("OTP_EXPIRED", "OTP has expired or was not requested.");
        }

        if (!storedOtp.equals(submittedOtp.trim())) {
            Cache attemptsCache = getRequiredCache(RedisCacheConfig.CACHE_OTP_VERIFY_ATTEMPTS);
            Integer currentAttempts = attemptsCache.get(key, Integer.class);
            int nextAttempts = (currentAttempts == null) ? 1 : currentAttempts + 1;

            if (nextAttempts >= MAX_VERIFY_ATTEMPTS) {
                otpCache.evict(key);
                attemptsCache.evict(key);
                throw new BadRequestException(
                        "OTP_MAX_ATTEMPTS",
                        "Too many incorrect attempts. This OTP has been invalidated; please request a new one."
                );
            }

            attemptsCache.put(key, nextAttempts);
            throw new BadRequestException("INVALID_OTP", "The OTP entered is incorrect.");
        }

        // Success: auto-evict OTP, cooldown, and attempts
        otpCache.evict(key);
        getRequiredCache(RedisCacheConfig.CACHE_OTP_COOLDOWN).evict(key);
        getRequiredCache(RedisCacheConfig.CACHE_OTP_VERIFY_ATTEMPTS).evict(key);

        log.info("OTP verified and evicted from cache={} | key={}", RedisCacheConfig.CACHE_OTP, key);
    }

    private String normalizeKey(String identifier) {
        return identifier.trim().toLowerCase();
    }

    private Cache getRequiredCache(String cacheName) {
        Cache cache = cacheManager.getCache(cacheName);
        if (cache == null) {
            throw new IllegalStateException("Redis cache not configured: " + cacheName);
        }
        return cache;
    }
}
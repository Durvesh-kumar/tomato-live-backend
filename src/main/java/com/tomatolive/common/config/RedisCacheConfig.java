package com.tomatolive.common.config;

import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
@Configuration
@EnableCaching
public class RedisCacheConfig {

    // Cache names (use these constants across the entire project)
    public static final String CACHE_ORDER_STATUS = "order_status";
    public static final String CACHE_ORDERS = "orders";
    public static final String CACHE_CUSTOMER_ORDERS = "customer_orders";
    public static final String CACHE_RIDER_PROFILE = "rider_profile";
    public static final String CACHE_RESTAURANT_MENU = "restaurant_menu";
    public static final String CACHE_RIDER_ORDERS = "rider_orders";

    // Dispatch & Location caches (add with existing constants)
    public static final String CACHE_ORDER_LOCATION = "order:location";
    public static final String CACHE_OFFER_BY_ID = "rider_offer_by_id";
    public static final String CACHE_RIDER_OFFERS_CONTRACT = "rider_offers_contract";
    public static final String CACHE_RIDER_OFFERS_DETAILED = "rider_offers_detailed";

    // Payment caches
    public static final String CACHE_PAYMENTS = "payments";
    public static final String CACHE_PAYMENT_IDEMPOTENCY = "payment_idempotency";

    // Auth & Session caches
    public static final String CACHE_OTP = "auth_otp";
    public static final String CACHE_OTP_COOLDOWN = "auth_otp_cooldown";
    public static final String CACHE_OTP_SEND_COUNT = "auth_otp_send_count";
    public static final String CACHE_OTP_VERIFY_ATTEMPTS = "auth_otp_verify_attempts";
    public static final String CACHE_REFRESH_TOKEN = "auth_refresh_token";
    public static final String CACHE_DEVICE_INFO = "auth_device_info";
    public static final String CACHE_TOKEN_VERSION = "auth_token_version";

    /**
     * 1. StringRedisTemplate:
     * Used for Redis GEO (rider locations), Distributed Locks (SETNX), and 60s Heartbeat TTL.
     */
    @Bean
    public StringRedisTemplate stringRedisTemplate(RedisConnectionFactory connectionFactory) {
        return new StringRedisTemplate(connectionFactory);
    }

    /**
     * 2. RedisTemplate<String, Object>:
     * Uses Spring's built-in RedisSerializer.json() without deprecated Jackson2 classes.
     */
    @Bean
    public RedisTemplate<String, Object> redisTemplate(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, Object> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);

        StringRedisSerializer stringSerializer = new StringRedisSerializer();
        RedisSerializer<Object> jsonSerializer = RedisSerializer.json();

        template.setKeySerializer(stringSerializer);
        template.setHashKeySerializer(stringSerializer);
        template.setValueSerializer(jsonSerializer);
        template.setHashValueSerializer(jsonSerializer);

        template.afterPropertiesSet();
        return template;
    }

    /**
     * 3. RedisCacheManager (Centralized TTL management):
     * Controls custom TTLs for @Cacheable, @CachePut, @CacheEvict annotations and CacheManager lookups.
     */
    @Bean
    public RedisCacheManager cacheManager(RedisConnectionFactory connectionFactory) {
        RedisSerializer<Object> jsonSerializer = RedisSerializer.json();

        // Default TTL (10 minutes)
        RedisCacheConfiguration defaultConfig = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofMinutes(10))
                .disableCachingNullValues()
                .prefixCacheNameWith("tomato:live:")
                .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(jsonSerializer));

        // Module-specific custom TTL configurations
        Map<String, RedisCacheConfiguration> customCacheConfigs = new HashMap<>();
        customCacheConfigs.put(CACHE_ORDER_STATUS, defaultConfig.entryTtl(Duration.ofSeconds(30)));    // Live order status: 30s
        customCacheConfigs.put(CACHE_ORDERS, defaultConfig.entryTtl(Duration.ofMinutes(30)));          // Order details: 30m
        customCacheConfigs.put(CACHE_CUSTOMER_ORDERS, defaultConfig.entryTtl(Duration.ofMinutes(10))); // Customer orders list: 10m
        customCacheConfigs.put(CACHE_RIDER_PROFILE, defaultConfig.entryTtl(Duration.ofMinutes(5)));    // Rider profile: 5m
        customCacheConfigs.put(CACHE_RESTAURANT_MENU, defaultConfig.entryTtl(Duration.ofMinutes(30))); // Restaurant menu: 30m
        customCacheConfigs.put(CACHE_RIDER_ORDERS, defaultConfig.entryTtl(Duration.ofMinutes(5)));

        // Payment TTLs
        customCacheConfigs.put(CACHE_PAYMENTS, defaultConfig.entryTtl(Duration.ofMinutes(15)));             // Payment details/status: 15m
        customCacheConfigs.put(CACHE_PAYMENT_IDEMPOTENCY, defaultConfig.entryTtl(Duration.ofHours(24)));    // Idempotency key cache: 24h

        // Auth & Session TTLs
        customCacheConfigs.put(CACHE_OTP, defaultConfig.entryTtl(Duration.ofMinutes(5)));                    // OTP: 5m
        customCacheConfigs.put(CACHE_OTP_COOLDOWN, defaultConfig.entryTtl(Duration.ofMinutes(1)));           // Resend cooldown: 1m
        customCacheConfigs.put(CACHE_OTP_SEND_COUNT, defaultConfig.entryTtl(Duration.ofMinutes(15)));        // Send limit window: 15m
        customCacheConfigs.put(CACHE_OTP_VERIFY_ATTEMPTS, defaultConfig.entryTtl(Duration.ofMinutes(5)));    // Wrong attempts window: 5m
        customCacheConfigs.put(CACHE_REFRESH_TOKEN, defaultConfig.entryTtl(Duration.ofDays(7)));             // Refresh token: 7d
        customCacheConfigs.put(CACHE_DEVICE_INFO, defaultConfig.entryTtl(Duration.ofDays(7)));               // Device info: 7d
        customCacheConfigs.put(CACHE_TOKEN_VERSION, defaultConfig.entryTtl(Duration.ofDays(7)));             // Token version: 7d

        // Dispatch & Location TTLs
        customCacheConfigs.put(CACHE_ORDER_LOCATION, defaultConfig.entryTtl(Duration.ofMinutes(5)));
        customCacheConfigs.put(CACHE_OFFER_BY_ID, defaultConfig.entryTtl(Duration.ofSeconds(30)));
        customCacheConfigs.put(CACHE_RIDER_OFFERS_CONTRACT, defaultConfig.entryTtl(Duration.ofSeconds(30)));
        customCacheConfigs.put(CACHE_RIDER_OFFERS_DETAILED, defaultConfig.entryTtl(Duration.ofSeconds(30)));

        return RedisCacheManager.builder(connectionFactory)
                .cacheDefaults(defaultConfig)
                .withInitialCacheConfigurations(customCacheConfigs)
                .build();
    }
}
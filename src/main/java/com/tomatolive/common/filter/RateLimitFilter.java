package com.tomatolive.common.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.exception.ApiErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Redis-backed fixed-window rate limiter using StringRedisTemplate.
 * Limits requests per client IP (or Bearer token) and returns HTTP 429
 * in the standard ApiErrorResponse format when the limit is exceeded.
 */
@Slf4j
@Component
@ConditionalOnBean(StringRedisTemplate.class)
@EnableConfigurationProperties(RateLimitFilter.RateLimitProperties.class)
public class RateLimitFilter extends OncePerRequestFilter {

    private static final String KEY_PREFIX = "tomato:live:rate_limit:";
    private static final List<String> EXCLUDED_PREFIXES = List.of(
            "/api/payments/webhook",
            "/api/eval/",
            "/docs",
            "/swagger-ui",
            "/v3/api-docs",
            "/actuator/health"
    );

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final RateLimitProperties properties;

    public RateLimitFilter(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            RateLimitProperties properties
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        if (!properties.isEnabled()) {
            return true;
        }
        String path = request.getRequestURI();
        return EXCLUDED_PREFIXES.stream().anyMatch(path::startsWith);
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {

        long maxRequests = properties.getMaxRequests();
        long windowSeconds = properties.getWindowSeconds();

        String clientKey = resolveClientKey(request);
        String redisKey = KEY_PREFIX + clientKey;

        try {
            Long currentCount = redisTemplate.opsForValue().increment(redisKey);

            // Set TTL only on the first request in the current window
            if (currentCount != null && currentCount == 1L) {
                redisTemplate.expire(redisKey, Duration.ofSeconds(windowSeconds));
            }

            long count = currentCount != null ? currentCount : 0L;
            long remaining = Math.max(0L, maxRequests - count);

            response.setHeader("X-RateLimit-Limit", String.valueOf(maxRequests));
            response.setHeader("X-RateLimit-Remaining", String.valueOf(remaining));

            if (count > maxRequests) {
                log.warn("Rate limit exceeded for clientKey={} on path={}", clientKey, request.getRequestURI());
                writeRateLimitError(request, response, windowSeconds);
                return;
            }
        } catch (Exception ex) {
            // Fail-open: never block legitimate traffic if Redis is temporarily unavailable
            log.warn("Redis rate limiter error, allowing request through: {}", ex.getMessage());
        }

        filterChain.doFilter(request, response);
    }

    private String resolveClientKey(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ") && authHeader.length() > 16) {
            return "tok:" + authHeader.substring(authHeader.length() - 16);
        }

        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return "ip:" + forwarded.split(",")[0].trim();
        }
        return "ip:" + request.getRemoteAddr();
    }

    private void writeRateLimitError(
            HttpServletRequest request,
            HttpServletResponse response,
            long windowSeconds
    ) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);

        ApiErrorResponse error = ApiErrorResponse.builder()
                .timestamp(Instant.now())
                .status(HttpStatus.TOO_MANY_REQUESTS.value())
                .error(HttpStatus.TOO_MANY_REQUESTS.getReasonPhrase())
                .code("RATE_LIMIT_EXCEEDED")
                .message("Too many requests. Please try again after " + windowSeconds + " seconds.")
                .path(request.getRequestURI())
                .trackerId(MDC.get(RequestTrackerFilter.MDC_KEY))
                .build();

        response.getWriter().write(objectMapper.writeValueAsString(error));
    }

    @Getter
    @Setter
    @ConfigurationProperties(prefix = "app.rate-limit")
    public static class RateLimitProperties {
        private boolean enabled = true;
        private long maxRequests = 100;
        private long windowSeconds = 60;
    }
}
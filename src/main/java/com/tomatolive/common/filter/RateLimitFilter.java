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
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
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
 * Redis-backed fixed-window rate limiter implemented as a {@link OncePerRequestFilter}.
 *
 * <p>Limits incoming requests per client identifier (derived from the Bearer token suffix
 * when authenticated, or the client's IP address otherwise). Uses {@link StringRedisTemplate}
 * for lightweight atomic counters with automatic window expiration.</p>
 *
 * <p>Key design choices:
 * <ul>
 *     <li><b>Fail-open for Redis outages:</b> If Redis is unreachable, requests are allowed
 *         through rather than taking down the API.</li>
 *     <li><b>Safe error writing:</b> The {@code 429 Too Many Requests} JSON body is serialized
 *         <i>outside</i> the Redis {@code try-catch} block and <i>before</i> calling
 *         {@link HttpServletResponse#getWriter()}, preventing half-committed responses and
 *         ensuring rate-limit rejections are never bypassed.</li>
 * </ul>
 * </p>
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE+1)
@ConditionalOnBean(StringRedisTemplate.class)
@EnableConfigurationProperties(RateLimitFilter.RateLimitProperties.class)
public class RateLimitFilter extends OncePerRequestFilter {

    /**
     * Redis key namespace prefix for all rate-limit counter entries.
     */
    private static final String KEY_PREFIX = "tomato:live:rate_limit:";

    /**
     * Endpoint prefixes excluded from rate limiting (webhooks, eval hooks, docs, and health checks).
     */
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

    /**
     * Constructs the filter with required Redis, JSON serialization, and configuration dependencies.
     *
     * @param redisTemplate template used for atomic counter increments and TTL management
     * @param objectMapper  Jackson mapper (must have {@code JavaTimeModule} registered for {@link Instant})
     * @param properties    externalized rate-limit settings bound from {@code app.rate-limit.*}
     */
    public RateLimitFilter(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            RateLimitProperties properties
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    /**
     * Skips filtering when rate limiting is globally disabled or the request URI
     * matches one of the excluded infrastructure/webhook prefixes.
     */
    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        if (!properties.isEnabled()) {
            return true;
        }
        String path = request.getRequestURI();
        return EXCLUDED_PREFIXES.stream().anyMatch(path::startsWith);
    }

    /**
     * Enforces the fixed-window request quota for the current client.
     * Attaches standard {@code X-RateLimit-Limit} and {@code X-RateLimit-Remaining} headers
     * to every evaluated response, and short-circuits with HTTP {@code 429} once exceeded.
     */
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

        boolean limitExceeded = false;

        try {
            // Atomically increment the request counter for the current client window
            Long currentCount = redisTemplate.opsForValue().increment(redisKey);

            // Set expiration TTL only when creating the key (first request in the window)
            if (currentCount != null && currentCount == 1L) {
                redisTemplate.expire(redisKey, Duration.ofSeconds(windowSeconds));
            }

            long count = currentCount != null ? currentCount : 0L;
            long remaining = Math.max(0L, maxRequests - count);

            // Expose rate-limit quota metadata to clients via response headers
            response.setHeader("X-RateLimit-Limit", String.valueOf(maxRequests));
            response.setHeader("X-RateLimit-Remaining", String.valueOf(remaining));

            if (count > maxRequests) {
                limitExceeded = true;
            }
        } catch (Exception ex) {
            // Fail-open ONLY when Redis itself is unavailable so legitimate traffic is not blocked
            log.warn("Redis rate limiter error, allowing request through: {}", ex.getMessage());
        }

        // Handle quota rejection outside the try-catch so serialization/IO errors cannot bypass the limit
        if (limitExceeded) {
            log.warn("Rate limit exceeded for clientKey={} on path={}", clientKey, request.getRequestURI());
            writeRateLimitError(request, response, windowSeconds);
            return;
        }

        filterChain.doFilter(request, response);
    }

    /**
     * Derives a unique rate-limit key for the caller.
     * Prefers the trailing 16 characters of the Bearer token when present so users
     * behind a shared NAT/IP are tracked independently; falls back to the client IP
     * (respecting the {@code X-Forwarded-For} proxy header).
     *
     * @param request incoming HTTP request
     * @return scoped client identifier prefixed with {@code tok:} or {@code ip:}
     */
    private String resolveClientKey(HttpServletRequest request) {
        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ") && authHeader.length() > 16) {
            return "tok:" + authHeader.substring(authHeader.length() - 16);
        }

        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            // Use the leftmost IP in X-Forwarded-For, which represents the original client
            return "ip:" + forwarded.split(",")[0].trim();
        }
        return "ip:" + request.getRemoteAddr();
    }

    /**
     * Writes a standardized HTTP {@code 429 Too Many Requests} JSON error response.
     * Serializes the payload before accessing {@link HttpServletResponse#getWriter()}
     * to avoid {@code IllegalStateException} or partially committed responses.
     *
     * @param request       incoming HTTP request used to populate the error path
     * @param response      HTTP response to write the error payload into
     * @param windowSeconds configured window duration included in the user-facing message
     */
    private void writeRateLimitError(
            HttpServletRequest request,
            HttpServletResponse response,
            long windowSeconds
    ) throws IOException {
        if (response.isCommitted()) {
            return;
        }

        ApiErrorResponse error = ApiErrorResponse.builder()
                .timestamp(Instant.now())
                .status(HttpStatus.TOO_MANY_REQUESTS.value())
                .error(HttpStatus.TOO_MANY_REQUESTS.getReasonPhrase())
                .code("RATE_LIMIT_EXCEEDED")
                .message("Too many requests. Please try again after " + windowSeconds + " seconds.")
                .path(request.getRequestURI())
                .trackerId(MDC.get(RequestTrackerFilter.MDC_KEY))
                .build();

        // Serialize to JSON string BEFORE obtaining the writer so any mapping error fails cleanly
        String jsonBody = objectMapper.writeValueAsString(error);

        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(jsonBody);
        response.getWriter().flush();
    }

    /**
     * Externalized configuration properties for the rate limiter,
     * bound to the {@code app.rate-limit} prefix in application properties.
     */
    @Getter
    @Setter
    @ConfigurationProperties(prefix = "app.rate-limit")
    public static class RateLimitProperties {
        /** Enables or disables the rate limiter globally (default: {@code true}). */
        private boolean enabled = true;

        /** Maximum allowed requests per client within a single window (default: {@code 100}). */
        private long maxRequests = 100;

        /** Fixed window duration in seconds before the counter resets (default: {@code 60}). */
        private long windowSeconds = 60;
    }
}
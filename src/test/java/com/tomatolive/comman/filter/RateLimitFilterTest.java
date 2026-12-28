package com.tomatolive.comman.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.tomatolive.common.filter.RateLimitFilter;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RateLimitFilterTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private FilterChain filterChain;

    private RateLimitFilter.RateLimitProperties properties;
    private RateLimitFilter rateLimitFilter;

    @BeforeEach
    void setUp() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());

        properties = new RateLimitFilter.RateLimitProperties();
        properties.setEnabled(true);
        properties.setMaxRequests(3L);
        properties.setWindowSeconds(60L);

        rateLimitFilter = new RateLimitFilter(redisTemplate, objectMapper, properties);

        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @Test
    @DisplayName("1. First request within limit sets TTL, rate headers, and passes through")
    void withinLimit_firstRequest_shouldAllowAndSetExpire() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/orders/my-orders");
        request.setRemoteAddr("127.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(valueOperations.increment("tomato:live:rate_limit:ip:127.0.0.1")).thenReturn(1L);

        rateLimitFilter.doFilter(request, response, filterChain);

        verify(redisTemplate).expire(eq("tomato:live:rate_limit:ip:127.0.0.1"), eq(Duration.ofSeconds(60)));
        verify(filterChain).doFilter(request, response);
        assertThat(response.getHeader("X-RateLimit-Limit")).isEqualTo("3");
        assertThat(response.getHeader("X-RateLimit-Remaining")).isEqualTo("2");
    }

    @Test
    @DisplayName("2. Exceeding limit returns 429 Too Many Requests and blocks chain")
    void exceedingLimit_shouldReturn429() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/orders/my-orders");
        request.setRemoteAddr("127.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(valueOperations.increment("tomato:live:rate_limit:ip:127.0.0.1")).thenReturn(4L);

        rateLimitFilter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(response.getContentAsString()).contains("RATE_LIMIT_EXCEEDED");
    }

    @Test
    @DisplayName("3. Bearer token uses token-scoped Redis key instead of IP")
    void bearerToken_shouldUseTokenKey() throws Exception {
        String token = "eyJhbGciOiJIUzI1NiJ9.payload.1234567890ABCDEF";
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/orders/my-orders");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(valueOperations.increment("tomato:live:rate_limit:tok:1234567890ABCDEF")).thenReturn(2L);

        rateLimitFilter.doFilter(request, response, filterChain);

        // Fixed: match expire(String, Duration) overload instead of Expiration
        verify(redisTemplate, never()).expire(anyString(), any(Duration.class));
        verify(filterChain).doFilter(request, response);
        assertThat(response.getHeader("X-RateLimit-Remaining")).isEqualTo("1");
    }

    @Test
    @DisplayName("4. X-Forwarded-For uses first proxy IP")
    void forwardedFor_shouldUseFirstIp() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/orders/my-orders");
        request.addHeader("X-Forwarded-For", "203.0.113.10, 10.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(valueOperations.increment("tomato:live:rate_limit:ip:203.0.113.10")).thenReturn(1L);

        rateLimitFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }

    @Test
    @DisplayName("5. Webhook and docs paths bypass rate limiter")
    void whitelistedPaths_shouldBypassFilter() throws Exception {
        MockHttpServletRequest webhookReq = new MockHttpServletRequest("POST", "/api/payments/webhook");
        MockHttpServletResponse webhookRes = new MockHttpServletResponse();

        MockHttpServletRequest docsReq = new MockHttpServletRequest("GET", "/docs");
        MockHttpServletResponse docsRes = new MockHttpServletResponse();

        rateLimitFilter.doFilter(webhookReq, webhookRes, filterChain);
        rateLimitFilter.doFilter(docsReq, docsRes, filterChain);

        verifyNoInteractions(redisTemplate);
        verify(filterChain, times(2)).doFilter(any(), any());
    }

    @Test
    @DisplayName("6. Disabled property bypasses rate limiter")
    void disabledProperties_shouldBypassFilter() throws Exception {
        properties.setEnabled(false);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/orders/my-orders");
        MockHttpServletResponse response = new MockHttpServletResponse();

        rateLimitFilter.doFilter(request, response, filterChain);

        verifyNoInteractions(redisTemplate);
        verify(filterChain).doFilter(request, response);
    }

    @Test
    @DisplayName("7. Redis failure fails open and allows request through")
    void redisFailure_shouldFailOpen() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/orders/my-orders");
        request.setRemoteAddr("127.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();

        when(valueOperations.increment(anyString())).thenThrow(new RuntimeException("Redis timeout"));

        rateLimitFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
    }
}
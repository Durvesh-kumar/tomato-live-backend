package com.tomatolive.common.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestTrackerFilter extends OncePerRequestFilter {

    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    public static final String MDC_KEY = "requestTrackerId";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        // 1. Check if client/API gateway already sent X-Request-Id
        String trackerId = request.getHeader(REQUEST_ID_HEADER);
        if (trackerId == null || trackerId.isBlank()) {
            // Generate a short, readable ID (e.g., "REQ-a1b2c3d4")
            trackerId = "REQ-" + UUID.randomUUID().toString().substring(0, 8);
        }

        // 2. Store in MDC for this HTTP thread (available everywhere in this request)
        MDC.put(MDC_KEY, trackerId);
        // 3. Send it back in response header (helpful for debugging in Postman/Frontend)
        response.setHeader(REQUEST_ID_HEADER, trackerId);

        try {
            filterChain.doFilter(request, response);
        } finally {
            // 4. Always clear MDC so pooled Tomcat threads don't leak old IDs!
            MDC.remove(MDC_KEY);
        }
    }
}
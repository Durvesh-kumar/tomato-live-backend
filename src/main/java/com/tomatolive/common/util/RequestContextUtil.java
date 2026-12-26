package com.tomatolive.common.util;
import com.tomatolive.common.dto.RequestContextInfo;
import jakarta.servlet.http.HttpServletRequest;

public final class RequestContextUtil {

    private static final String AUTH_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String REFRESH_TOKEN_HEADER = "X-Refresh-Token";

    private RequestContextUtil() {}

    public static RequestContextInfo extract(HttpServletRequest request) {
        if (request == null) {
            return new RequestContextInfo( null, null, "UNKNOWN", "UNKNOWN", null, null, null);
        }

        // 1. Extract Access Token (case-insensitive "Bearer " check)
        String accessToken = null;
        String authHeader = request.getHeader(AUTH_HEADER);
        if (authHeader != null && authHeader.length() > BEARER_PREFIX.length()
                && authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            accessToken = authHeader.substring(BEARER_PREFIX.length()).trim();
        }

        // 2. Extract Refresh Token from X-Refresh-Token header
        String refreshToken = request.getHeader(REFRESH_TOKEN_HEADER);
        if (refreshToken != null && !refreshToken.isBlank()) {
            refreshToken = refreshToken.trim();
            // अगर गलती से कोई इसमें भी "Bearer " लगा दे तो उसे हटा दो
            if (refreshToken.length() > BEARER_PREFIX.length()
                    && refreshToken.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
                refreshToken = refreshToken.substring(BEARER_PREFIX.length()).trim();
            }
        } else {
            refreshToken = null;
        }

        // 3. Extract Device Info
        String deviceInfo = request.getHeader("X-Device-Info");
        if (deviceInfo == null || deviceInfo.isBlank()) {
            deviceInfo = request.getHeader("User-Agent");
        }
        if (deviceInfo == null || deviceInfo.isBlank()) {
            deviceInfo = "UNKNOWN";
        }

        // 4. Extract Real Client IP Address (handles Nginx/Proxies)
        String ipAddress = request.getHeader("X-Forwarded-For");
        if (ipAddress != null && !ipAddress.isBlank()) {
            ipAddress = ipAddress.split(",")[0].trim();
        } else {
            ipAddress = request.getHeader("X-Real-IP");
        }
        if (ipAddress == null || ipAddress.isBlank()) {
            ipAddress = request.getRemoteAddr();
        }

        // 5. Extract Optional Location Headers
        String latitude = request.getHeader("X-Latitude");
        String longitude = request.getHeader("X-Longitude");
        String location = request.getHeader("X-Location");

        return new RequestContextInfo(
                accessToken,
                refreshToken,
                deviceInfo,
                ipAddress,
                latitude,
                longitude,
                location
        );
    }
}
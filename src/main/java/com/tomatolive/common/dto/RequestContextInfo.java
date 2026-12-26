package com.tomatolive.common.dto;

public record RequestContextInfo(
        String accessToken,       // Clean token after stripping the "Bearer " prefix
        String refreshToken,
        String deviceInfo,   // X-Device-Info header or default User-Agent
        String ipAddress,    // Real client IP address (with Proxy/Nginx support)
        String latitude,     // From X-Latitude header (if provided by the client)
        String longitude,    // From X-Longitude header (if provided by the client)
        String location      // From X-Location header or combined "lat,lng"
) {}
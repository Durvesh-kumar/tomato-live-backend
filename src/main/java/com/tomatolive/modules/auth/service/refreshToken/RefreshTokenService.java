package com.tomatolive.modules.auth.service.refreshToken;

import com.tomatolive.modules.auth.entity.User;

public interface RefreshTokenService {

    /**
     * Generates a new refresh token for the user and stores it in Redis along with optional
     * deviceInfo using the user ID as the key. Also keeps tokenVersion synced in CacheManager.
     */
    String createRefreshToken(User user, String deviceInfo);

    /**
     * Caches the user's current tokenVersion in CacheManager keyed by userId.
     */
    void cacheTokenVersion(String userId, Integer version);

    /**
     * Retrieves the active tokenVersion from CacheManager, falling back to the database on a cache miss.
     */
    Integer getCurrentTokenVersion(String userId);

    /**
     * Validates the incoming refresh token against expiration, Redis storage,
     * and the user's active tokenVersion.
     */
    User verifyRefreshToken(String refreshToken);

    /**
     * Deletes the active refresh token and cached deviceInfo from Redis by userId (single-device logout).
     */
    void deleteByUserId(String userId);

    /**
     * Increments tokenVersion in DB & CacheManager and clears Redis session keys,
     * immediately invalidating all existing tokens (logout-all / password reset).
     */
    void revokeAllUserTokens(User user);
}
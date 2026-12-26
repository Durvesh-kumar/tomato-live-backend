package com.tomatolive.modules.auth.service.refreshToken.imp;

import com.tomatolive.common.config.RedisCacheConfig;
import com.tomatolive.common.util.JwtUtils;
import com.tomatolive.modules.auth.entity.User;
import com.tomatolive.modules.auth.repository.AuthRepository;
import com.tomatolive.modules.auth.service.refreshToken.RefreshTokenService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import java.util.UUID;
@Slf4j
@Service
@RequiredArgsConstructor
public class RefreshTokenServiceImpl implements RefreshTokenService {

    private final CacheManager cacheManager;
    private final JwtUtils jwtUtils;
    private final AuthRepository authRepository;

    /**
     * Generates a new refresh token for the user and caches the refresh token,
     * optional deviceInfo, and current tokenVersion in CacheManager keyed by userId.
     */
    @Override
    public String createRefreshToken(User user, String deviceInfo) {
        String userId = user.getId().toString();
        String refreshToken = jwtUtils.generateRefreshToken(user);

        putValue(RedisCacheConfig.CACHE_REFRESH_TOKEN, userId, refreshToken);

        if (deviceInfo != null && !deviceInfo.isBlank()) {
            putValue(RedisCacheConfig.CACHE_DEVICE_INFO, userId, deviceInfo);
        }

        cacheTokenVersion(userId, user.getTokenVersion());

        log.debug("Created refresh token and cached session for userId={}", userId);
        return refreshToken;
    }

    /**
     * Caches the user's current tokenVersion in CacheManager keyed by userId.
     */
    @Override
    public void cacheTokenVersion(String userId, Integer version) {
        putValue(RedisCacheConfig.CACHE_TOKEN_VERSION, userId, version);
    }

    /**
     * Retrieves the active tokenVersion from CacheManager. Falls back to the database
     * on a cache miss and repopulates the cache.
     */
    @Override
    public Integer getCurrentTokenVersion(String userId) {
        Integer cachedVersion = getValue(RedisCacheConfig.CACHE_TOKEN_VERSION, userId, Integer.class);
        if (cachedVersion != null) {
            return cachedVersion;
        }

        // Cache miss fallback: load from DB using UUID and populate cache
        User user = findUserById(userId);
        Integer dbVersion = user.getTokenVersion();
        cacheTokenVersion(userId, dbVersion);
        return dbVersion;
    }

    /**
     * Validates the incoming refresh token against expiration, CacheManager storage,
     * and the user's active tokenVersion. Gives first priority to email lookup,
     * falling back to phone if not found by email.
     */
    @Override
    public User verifyRefreshToken(String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new BadCredentialsException("Refresh token is missing");
        }

        // Reject if the JWT itself has expired
        if (jwtUtils.isTokenExpired(refreshToken)) {
            throw new BadCredentialsException("Refresh token has expired");
        }

        // Extract identifier from JWT; check email first, then fall back to phone
        String id = jwtUtils.extractClaim(refreshToken, claims-> claims.get("id", String.class));
        User user = authRepository.findById(UUID.fromString(id))
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        String userId = user.getId().toString();
        String savedToken = getValue(RedisCacheConfig.CACHE_REFRESH_TOKEN, userId, String.class);

        // Ensure the incoming token matches the active token stored in CacheManager
        if (savedToken == null || !savedToken.equals(refreshToken)) {
            throw new BadCredentialsException("Invalid or revoked refresh token");
        }

        // Verify tokenVersion against CacheManager to reject invalidated sessions
        Integer tokenVersionFromJwt = jwtUtils.extractTokenVersion(refreshToken);
        Integer activeVersion = getCurrentTokenVersion(userId);

        if (tokenVersionFromJwt == null || !tokenVersionFromJwt.equals(activeVersion)) {
            deleteByUserId(userId);
            throw new BadCredentialsException("Refresh token has been revoked");
        }

        return user;
    }

    /**
     * Evicts the active refresh token and cached deviceInfo from CacheManager for a single user.
     */
    @Override
    public void deleteByUserId(String userId) {
        evictKey(RedisCacheConfig.CACHE_REFRESH_TOKEN, userId);
        evictKey(RedisCacheConfig.CACHE_DEVICE_INFO, userId);
        log.debug("Evicted refresh token and device info from cache for userId={}", userId);
    }

    /**
     * Increments tokenVersion in both the database and CacheManager, and evicts
     * active session caches—immediately invalidating all existing tokens.
     */
    @Override
    @Transactional
    public void revokeAllUserTokens(User user) {
        String userId = user.getId().toString();

        // Increment tokenVersion in DB to persist across Redis restarts
        int newVersion = user.getTokenVersion() + 1;
        user.setTokenVersion(newVersion);
        authRepository.save(user);

        // Immediately update CacheManager so all existing tokens fail validation
        cacheTokenVersion(userId, newVersion);

        // Clean up active refresh token and device info caches
        deleteByUserId(userId);
        log.debug("Revoked all tokens for userId={} (new tokenVersion={})", userId, newVersion);
    }

    private void putValue(String cacheName, String key, Object value) {
        Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.put(key, value);
        }
    }

    private <T> T getValue(String cacheName, String key, Class<T> type) {
        Cache cache = cacheManager.getCache(cacheName);
        return (cache != null) ? cache.get(key, type) : null;
    }

    private void evictKey(String cacheName, String key) {
        Cache cache = cacheManager.getCache(cacheName);
        if (cache != null) {
            cache.evict(key);
        }
    }

    /**
     * Helper to look up a User by String UUID.
     */
    private User findUserById(String userId) {
        return authRepository.findById(UUID.fromString(userId))
                .orElseThrow(() -> new UsernameNotFoundException("User not found with id: " + userId));
    }
}
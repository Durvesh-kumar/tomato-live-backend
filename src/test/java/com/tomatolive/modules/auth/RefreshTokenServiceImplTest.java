package com.tomatolive.modules.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tomatolive.common.config.RedisCacheConfig;
import com.tomatolive.common.util.JwtUtils;
import com.tomatolive.modules.auth.entity.User;
import com.tomatolive.modules.auth.enums.Role;
import com.tomatolive.modules.auth.enums.UserStatus;
import com.tomatolive.modules.auth.repository.AuthRepository;
import com.tomatolive.modules.auth.service.refreshToken.imp.RefreshTokenServiceImpl;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.security.authentication.BadCredentialsException;

@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceImplTest {

    @Mock
    private CacheManager cacheManager;

    @Mock
    private Cache refreshTokenCache;

    @Mock
    private Cache deviceInfoCache;

    @Mock
    private Cache tokenVersionCache;

    @Mock
    private JwtUtils jwtUtils;

    @Mock
    private AuthRepository authRepository;

    private RefreshTokenServiceImpl service;

    private User user;

    @BeforeEach
    void setUp() {
        lenient().when(cacheManager.getCache(RedisCacheConfig.CACHE_REFRESH_TOKEN)).thenReturn(refreshTokenCache);
        lenient().when(cacheManager.getCache(RedisCacheConfig.CACHE_DEVICE_INFO)).thenReturn(deviceInfoCache);
        lenient().when(cacheManager.getCache(RedisCacheConfig.CACHE_TOKEN_VERSION)).thenReturn(tokenVersionCache);

        service = new RefreshTokenServiceImpl(cacheManager, jwtUtils, authRepository);

        user = User.builder()
                .id(UUID.randomUUID())
                .name("Durvesh")
                .email("durvesh@example.com")
                .role(Role.CUSTOMER)
                .status(UserStatus.ACTIVE)
                .tokenVersion(1)
                .build();
    }

    @Test
    @DisplayName("createRefreshToken - generates JWT and caches token, deviceInfo, and version")
    void createRefreshToken_cachesSession() {
        when(jwtUtils.generateRefreshToken(user)).thenReturn("refresh-jwt");

        String token = service.createRefreshToken(user, "Windows 11");

        assertThat(token).isEqualTo("refresh-jwt");
        verify(refreshTokenCache).put(user.getId().toString(), "refresh-jwt");
        verify(deviceInfoCache).put(user.getId().toString(), "Windows 11");
        verify(tokenVersionCache).put(user.getId().toString(), 1);
    }

    @Test
    @DisplayName("getCurrentTokenVersion - falls back to DB on cache miss and populates cache")
    void getCurrentTokenVersion_cacheMiss_loadsFromDb() {
        String userId = user.getId().toString();
        when(tokenVersionCache.get(userId, Integer.class)).thenReturn(null);
        when(authRepository.findById(user.getId())).thenReturn(Optional.of(user));

        Integer version = service.getCurrentTokenVersion(userId);

        assertThat(version).isEqualTo(1);
        verify(tokenVersionCache).put(userId, 1);
    }

    @Test
    @DisplayName("verifyRefreshToken - valid token matching cache and version returns User")
    void verifyRefreshToken_valid_returnsUser() {
        String token = "valid-refresh";
        Claims claims = Jwts.claims().add("id", user.getId().toString()).build();

        when(jwtUtils.isTokenExpired(token)).thenReturn(false);
        when(jwtUtils.extractClaim(eqOrAnyClaims(), any())).thenReturn(user.getId().toString());
        when(authRepository.findById(user.getId())).thenReturn(Optional.of(user));
        when(refreshTokenCache.get(user.getId().toString(), String.class)).thenReturn(token);
        when(jwtUtils.extractTokenVersion(token)).thenReturn(1);
        when(tokenVersionCache.get(user.getId().toString(), Integer.class)).thenReturn(1);

        User verified = service.verifyRefreshToken(token);

        assertThat(verified.getId()).isEqualTo(user.getId());
    }

    @Test
    @DisplayName("verifyRefreshToken - mismatched token throws BadCredentialsException")
    void verifyRefreshToken_revokedToken_throwsBadCredentials() {
        String token = "old-refresh";
        when(jwtUtils.isTokenExpired(token)).thenReturn(false);
        when(jwtUtils.extractClaim(eqOrAnyClaims(), any())).thenReturn(user.getId().toString());
        when(authRepository.findById(user.getId())).thenReturn(Optional.of(user));
        when(refreshTokenCache.get(user.getId().toString(), String.class)).thenReturn("different-refresh");

        assertThatThrownBy(() -> service.verifyRefreshToken(token))
                .isInstanceOf(BadCredentialsException.class);
    }

    @Test
    @DisplayName("revokeAllUserTokens - increments version in DB, updates cache, and evicts session")
    void revokeAllUserTokens_incrementsAndEvicts() {
        when(authRepository.save(user)).thenReturn(user);

        service.revokeAllUserTokens(user);

        assertThat(user.getTokenVersion()).isEqualTo(2);
        verify(authRepository, times(1)).save(user);
        verify(tokenVersionCache).put(user.getId().toString(), 2);
        verify(refreshTokenCache).evict(user.getId().toString());
        verify(deviceInfoCache).evict(user.getId().toString());
    }

    private static String eqOrAnyClaims() {
        return org.mockito.ArgumentMatchers.anyString();
    }
}
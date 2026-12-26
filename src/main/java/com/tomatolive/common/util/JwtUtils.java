package com.tomatolive.common.util;

import com.tomatolive.modules.auth.entity.User;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;
@Component
@RequiredArgsConstructor
public class JwtUtils {

    private static final String BLACKLIST_KEY_PREFIX = "tomato:live:jwt:blacklist:";

    private final StringRedisTemplate redisTemplate;

    @Value("${app.jwt.secret}")
    private String secretKey;

    // Refresh token validity duration (defaults to 7 days)
    @Value("${app.jwt.refresh-token-expiration-ms:604800000}")
    private long refreshTokenExpirationMs;

    // Access token validity duration (defaults to 15 minutes)
    @Value("${app.jwt.access-token-expiration-ms:900000}")
    private long jwtExpirationMs;

    // 1. Generate Token Helpers
    public String generateToken(UserDetails userDetails) {
        return generateToken(new HashMap<>(), userDetails.getUsername(), jwtExpirationMs);
    }

    public String generateToken(Map<String, Object> extraClaims, UserDetails userDetails) {
        return generateToken(extraClaims, userDetails.getUsername(), jwtExpirationMs);
    }

    private String generateToken(Map<String, Object> extraClaims, String subject, long expirationMs) {
        Instant now = Instant.now();
        Instant expiry = now.plusMillis(expirationMs);

        return Jwts.builder()
                .claims(extraClaims)
                .subject(subject)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiry))
                .signWith(getSigningKey())
                .compact();
    }

    /**
     * Generates an access token containing the user's role and current tokenVersion.
     * Uses email as subject when available, falling back to phone.
     */
    public String generateAccessToken(User user) {
        Map<String, Object> extraClaims = new HashMap<>();
        extraClaims.put("id", user.getId().toString());
        extraClaims.put("role", user.getRole().name());
        extraClaims.put("tokenVersion", user.getTokenVersion());
        extraClaims.put("type", "ACCESS");

        return generateToken(extraClaims, resolveIdentifier(user), jwtExpirationMs);
    }

    /**
     * Generates a long-lived refresh token containing the user's current tokenVersion.
     * Uses email as subject when available, falling back to phone.
     */
    public String generateRefreshToken(User user) {
        Map<String, Object> extraClaims = new HashMap<>();

        extraClaims.put("id", user.getId());
        extraClaims.put("tokenVersion", user.getTokenVersion());
        extraClaims.put("type", "REFRESH");

        return generateToken(extraClaims, resolveIdentifier(user), refreshTokenExpirationMs);
    }

    // 2. Extract Claims
    public String extractUsername(String token) {
        return extractClaim(token, Claims::getSubject);
    }

    public Date extractExpiration(String token) {
        return extractClaim(token, Claims::getExpiration);
    }

    public Integer extractTokenVersion(String token) {
        return extractClaim(token, claims -> claims.get("tokenVersion", Integer.class));
    }

    public <T> T extractClaim(String token, Function<Claims, T> claimsResolver) {
        final Claims claims = extractAllClaims(token);
        return claimsResolver.apply(claims);
    }

    public Claims extractAllClaims(String token) {
        return Jwts.parser()
                .verifyWith(getSigningKey())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    // 3. Token Validation (Expiry + Redis Blacklist)
    public boolean isTokenExpired(String token) {
        return extractExpiration(token).before(new Date());
    }

    public boolean isTokenValid(String token, UserDetails userDetails) {
        final String username = extractUsername(token);
        return username.equals(userDetails.getUsername())
                && !isTokenExpired(token)
                && !isTokenBlacklisted(token);
    }

    // 4. Redis Blacklist Helpers (dynamic remaining TTL per logged-out access token)
    public void blacklistToken(String token) {
        Instant expiration = extractExpiration(token).toInstant();
        Duration remainingTtl = Duration.between(Instant.now(), expiration);

        if (!remainingTtl.isNegative() && !remainingTtl.isZero()) {
            redisTemplate.opsForValue().set(
                    BLACKLIST_KEY_PREFIX + token,
                    "revoked",
                    remainingTtl
            );
        }
    }

    public boolean isTokenBlacklisted(String token) {
        return Boolean.TRUE.equals(redisTemplate.hasKey(BLACKLIST_KEY_PREFIX + token));
    }

    // 5. Internal Helpers
    private String resolveIdentifier(User user) {
        if (user.getEmail() != null && !user.getEmail().isBlank()) {
            return user.getEmail();
        }
        if (user.getPhone() != null && !user.getPhone().isBlank()) {
            return user.getPhone();
        }
        throw new IllegalStateException("User has neither email nor phone for JWT subject");
    }

    private SecretKey getSigningKey() {
        byte[] keyBytes = Decoders.BASE64.decode(secretKey);
        return Keys.hmacShaKeyFor(keyBytes);
    }
}
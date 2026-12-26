package com.tomatolive.common.security;

import com.tomatolive.common.util.JwtUtils;
import com.tomatolive.modules.auth.entity.User;
import com.tomatolive.modules.auth.repository.AuthRepository;
import com.tomatolive.modules.auth.service.refreshToken.RefreshTokenService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String AUTH_HEADER = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtUtils jwtUtils;
    private final AuthRepository repository;
    private final RefreshTokenService refreshTokenService;

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {

        String path = request.getRequestURI();
        if(path.startsWith("/api/eval/") || path.startsWith("/api/payments/webhook") || path.startsWith("/actuator")){
            filterChain.doFilter(request, response);
            return;
        }

        final String authHeader = request.getHeader(AUTH_HEADER);

        if (authHeader == null || !authHeader.startsWith(BEARER_PREFIX)) {
            filterChain.doFilter(request, response);
            return;
        }

        final String jwt = authHeader.substring(BEARER_PREFIX.length()).trim();

        try {
            // 1. Redis Blacklist check (single-device logout)
            if (jwtUtils.isTokenBlacklisted(jwt)) {
                log.warn("Blocked blacklisted JWT for URI [{}]", request.getRequestURI());
                filterChain.doFilter(request, response);
                return;
            }

            // 2. Validate expiration before hitting DB
            if (jwtUtils.isTokenExpired(jwt)) {
                log.warn("Blocked expired JWT for URI [{}]", request.getRequestURI());
                filterChain.doFilter(request, response);
                return;
            }

            if (SecurityContextHolder.getContext().getAuthentication() == null) {
                String userIdStr = jwtUtils.extractClaim(jwt, claims -> claims.get("id", String.class));

                if (userIdStr == null || userIdStr.isBlank()) {
                    log.warn("Missing 'id' claim in JWT for URI [{}]", request.getRequestURI());
                    filterChain.doFilter(request, response);
                    return;
                }

                // 3. Redis tokenVersion check (blocks tokens invalidated by logout-all / password reset)
                Integer jwtVersion = jwtUtils.extractTokenVersion(jwt);
                Integer activeVersion = refreshTokenService.getCurrentTokenVersion(userIdStr);

                if (jwtVersion == null || !jwtVersion.equals(activeVersion)) {
                    log.warn("Blocked revoked tokenVersion for userId={} (jwtVersion={}, activeVersion={}) URI [{}]",
                            userIdStr, jwtVersion, activeVersion, request.getRequestURI());
                    filterChain.doFilter(request, response);
                    return;
                }

                // 4. Load full fresh user from DB by UUID (no UserDetailsService username issue)
                UUID userId = UUID.fromString(userIdStr);
                User user = repository.findById(userId).orElse(null);

                if (user == null) {
                    log.warn("User not found for userId={} URI [{}]", userId, request.getRequestURI());
                    filterChain.doFilter(request, response);
                    return;
                }

                // 5. Wrap in UserPrincipal (contains id, name, email, phone, status, roles — NO password)
                UserPrincipal principal = UserPrincipal.from(user);

                UsernamePasswordAuthenticationToken authToken = new UsernamePasswordAuthenticationToken(
                        principal,
                        null,
                        principal.getAuthorities()
                );
                authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                SecurityContextHolder.getContext().setAuthentication(authToken);
            }
        } catch (Exception ex) {
            log.warn("JWT validation failed for URI [{}]: {}", request.getRequestURI(), ex.getMessage());
        }

        filterChain.doFilter(request, response);
    }
}
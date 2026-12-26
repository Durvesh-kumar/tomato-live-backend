package com.tomatolive.modules.auth.service.login.impl;


import com.tomatolive.common.enums.OtpPurpose;
import com.tomatolive.common.exception.BadRequestException;
import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.util.JwtUtils;
import com.tomatolive.common.util.NormalizedIdentifierHelper;
import com.tomatolive.common.util.ValidateUserStatus;
import com.tomatolive.modules.auth.dto.LoginRequest;
import com.tomatolive.modules.auth.dto.LoginResponse;
import com.tomatolive.modules.auth.dto.RefreshTokenRequest;
import com.tomatolive.modules.auth.dto.RefreshTokenResponse;
import com.tomatolive.modules.auth.entity.User;
import com.tomatolive.modules.auth.enums.UserStatus;
import com.tomatolive.modules.auth.repository.AuthRepository;
import com.tomatolive.modules.auth.service.login.LoginService;
import com.tomatolive.modules.auth.service.login.LoginStrategy;
import com.tomatolive.modules.auth.service.refreshToken.RefreshTokenService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.DisabledException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class LoginServiceImpl implements LoginService {

    private final List<LoginStrategy> strategies;
    private final JwtUtils jwtUtils;
    private final NormalizedIdentifierHelper normalizedIdentifierHelper;
    private final RefreshTokenService refreshTokenService;
    private final ValidateUserStatus validateUserStatus;
    private final AuthRepository repository;

    @Override
    public LoginResponse loginUser(LoginRequest requestDto, String deviceInfo) {
        // 1. Validate & normalize identifier (Email or Indian Phone) + check DB
        NormalizedIdentifierHelper.LookupContext lookup =
                normalizedIdentifierHelper.validateAndLookup(requestDto.identifier());
        String identifier = lookup.normalizedIdentifier();

        User existingUser = lookup.existingUser()
                .orElseThrow(() -> new BadRequestException(
                        "USER_NOT_FOUND",
                        "User not found for " + lookup.identifierType().toLowerCase() + ": " + identifier
                ));

        // 2. Validate account status before authentication
        validateUserStatus.validateUserStatus(existingUser.getStatus());

        // 3. Authenticate using the matching strategy (PASSWORD / OTP)
        User user = strategies.stream()
                .filter(s -> s.supports(requestDto.loginType()))
                .findFirst()
                .orElseThrow(() -> new ConflictException("Unsupported login type: " + requestDto.loginType()))
                .authenticate(existingUser, requestDto);

        // 4. Generate access token & cache refreshToken + deviceInfo + tokenVersion via CacheManager
        String accessToken = jwtUtils.generateAccessToken(user);
        String refreshToken = refreshTokenService.createRefreshToken(user, deviceInfo);

        log.debug("User logged in successfully: userId={}", user.getId());

        return LoginResponse.builder()
                .id(user.getId().toString())
                .name(user.getName())
                .email(user.getEmail())
                .phone(user.getPhone())
                .role(user.getRole())
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .tokenType("Bearer")
                .build();
    }

    @Transactional(readOnly = true)
    @Override
    public RefreshTokenResponse refreshToken(String refreshToken, String deviceInfo) {
        // 1. Verify incoming refresh token against CacheManager (refreshToken + tokenVersion)
        User existingUser = refreshTokenService.verifyRefreshToken(refreshToken);

        // 2. Validate user account status
        validateUserStatus.validateUserStatusPurpose(existingUser.getStatus(), OtpPurpose.LOGIN);

        if (existingUser.getStatus() != UserStatus.ACTIVE) {
            // Evict cached refreshToken & deviceInfo from CacheManager and deny access
            refreshTokenService.deleteByUserId(existingUser.getId().toString());
            throw new DisabledException("User account is " + existingUser.getStatus() + ", access denied");
        }

        // 3. Issue a new access token and rotate the refresh token in CacheManager
        String newAccessToken = jwtUtils.generateAccessToken(existingUser);
        String newRefreshToken = refreshTokenService.createRefreshToken(existingUser, deviceInfo);

        log.debug("Rotated tokens successfully for userId={}", existingUser.getId());

        return new RefreshTokenResponse(
                newAccessToken,
                newRefreshToken
        );
    }

    @Override
    public void logout(String refreshToken, String userId) {
        // 1. Blacklist the current access token for its remaining TTL
        if (refreshToken != null && !refreshToken.isBlank()) {
            jwtUtils.blacklistToken(refreshToken);
        }

        // 2. Evict active refresh token and deviceInfo from CacheManager
        refreshTokenService.deleteByUserId(userId);

        log.debug("User logged out from current device: userId={}", userId);
    }

    @Override
    @Transactional
    public void logoutAll(String accessToken, String userId) {
        // 1. Blacklist the current access token immediately
        if (accessToken != null && !accessToken.isBlank()) {
            jwtUtils.blacklistToken(accessToken);
        }

        log.debug("User logged out from all devices: userId={}", userId);

        // 2. Load user entity from DB using UUID
        User user = repository.findById(UUID.fromString(userId.trim()))
                .orElseThrow(() -> new BadRequestException("USER_NOT_FOUND", "User not found with id: " + userId));

        // 3. Increment tokenVersion in DB & CacheManager and evict session caches
        refreshTokenService.revokeAllUserTokens(user);


    }
}
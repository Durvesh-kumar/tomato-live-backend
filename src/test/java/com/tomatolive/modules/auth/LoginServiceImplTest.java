package com.tomatolive.modules.auth;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tomatolive.common.enums.OtpPurpose;
import com.tomatolive.common.exception.BadRequestException;
import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.util.JwtUtils;
import com.tomatolive.common.util.NormalizedIdentifierHelper;
import com.tomatolive.common.util.ValidateUserStatus;
import com.tomatolive.modules.auth.dto.LoginRequest;
import com.tomatolive.modules.auth.dto.LoginResponse;
import com.tomatolive.modules.auth.dto.RefreshTokenResponse;
import com.tomatolive.modules.auth.entity.User;
import com.tomatolive.modules.auth.enums.Role;
import com.tomatolive.modules.auth.enums.UserStatus;
import com.tomatolive.modules.auth.repository.AuthRepository;
import com.tomatolive.modules.auth.service.login.LoginStrategy;
import com.tomatolive.modules.auth.service.login.impl.LoginServiceImpl;
import com.tomatolive.modules.auth.service.refreshToken.RefreshTokenService;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class LoginServiceImplTest {

    @Mock
    private LoginStrategy loginStrategy;

    @Mock
    private JwtUtils jwtUtils;

    @Mock
    private NormalizedIdentifierHelper normalizedIdentifierHelper;

    @Mock
    private RefreshTokenService refreshTokenService;

    @Mock
    private ValidateUserStatus validateUserStatus;

    @Mock
    private AuthRepository repository;

    private LoginServiceImpl loginService;

    private User activeUser;

    @BeforeEach
    void setUp() {
        loginService = new LoginServiceImpl(
                List.of(loginStrategy),
                jwtUtils,
                normalizedIdentifierHelper,
                refreshTokenService,
                validateUserStatus,
                repository
        );

        activeUser = User.builder()
                .id(UUID.randomUUID())
                .name("Durvesh")
                .email("durvesh@example.com")
                .role(Role.CUSTOMER)
                .status(UserStatus.ACTIVE)
                .tokenVersion(0)
                .build();
    }

    @Test
    @DisplayName("loginUser - authenticates user and returns access + refresh tokens")
    void loginUser_success_returnsTokens() {
        LoginRequest request = LoginRequest.builder()
                .loginType("PASSWORD")
                .identifier("durvesh@example.com")
                .secret("Pass@123")
                .build();

        NormalizedIdentifierHelper.LookupContext lookup =
                new NormalizedIdentifierHelper.LookupContext("durvesh@example.com", "EMAIL", Optional.of(activeUser));

        when(normalizedIdentifierHelper.validateAndLookup("durvesh@example.com")).thenReturn(lookup);
        doNothing().when(validateUserStatus).validateUserStatus(UserStatus.ACTIVE);
        when(loginStrategy.supports("PASSWORD")).thenReturn(true);
        when(loginStrategy.authenticate(activeUser, request)).thenReturn(activeUser);
        when(jwtUtils.generateAccessToken(activeUser)).thenReturn("access-jwt");
        when(refreshTokenService.createRefreshToken(activeUser, "Chrome")).thenReturn("refresh-jwt");

        LoginResponse response = loginService.loginUser(request, "Chrome");

        assertThat(response.accessToken()).isEqualTo("access-jwt");
        assertThat(response.refreshToken()).isEqualTo("refresh-jwt");
        assertThat(response.tokenType()).isEqualTo("Bearer");
    }

    @Test
    @DisplayName("loginUser - unsupported loginType throws ConflictException")
    void loginUser_unsupportedType_throwsConflict() {
        LoginRequest request = LoginRequest.builder()
                .loginType("GOOGLE")
                .identifier("durvesh@example.com")
                .secret("token")
                .build();

        NormalizedIdentifierHelper.LookupContext lookup =
                new NormalizedIdentifierHelper.LookupContext("durvesh@example.com", "EMAIL", Optional.of(activeUser));

        when(normalizedIdentifierHelper.validateAndLookup("durvesh@example.com")).thenReturn(lookup);
        when(loginStrategy.supports("GOOGLE")).thenReturn(false);

        assertThatThrownBy(() -> loginService.loginUser(request, "Chrome"))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    @DisplayName("refreshToken - verifies and rotates access + refresh tokens")
    void refreshToken_valid_rotatesTokens() {
        when(refreshTokenService.verifyRefreshToken("old-refresh")).thenReturn(activeUser);
        doNothing().when(validateUserStatus).validateUserStatusPurpose(UserStatus.ACTIVE, OtpPurpose.LOGIN);
        when(jwtUtils.generateAccessToken(activeUser)).thenReturn("new-access");
        when(refreshTokenService.createRefreshToken(activeUser, "Chrome")).thenReturn("new-refresh");

        RefreshTokenResponse response = loginService.refreshToken("old-refresh", "Chrome");

        assertThat(response.accessToken()).isEqualTo("new-access");
        assertThat(response.refreshToken()).isEqualTo("new-refresh");
    }

    @Test
    @DisplayName("logout - blacklists token and deletes user session cache")
    void logout_blacklistsAndDeletesSession() {
        String userId = activeUser.getId().toString();

        loginService.logout("refresh-token", userId);

        verify(jwtUtils, times(1)).blacklistToken("refresh-token");
        verify(refreshTokenService, times(1)).deleteByUserId(userId);
    }

    @Test
    @DisplayName("logoutAll - blacklists token, loads user, and revokes all tokens")
    void logoutAll_revokesAllUserTokens() {
        String userId = activeUser.getId().toString();
        when(repository.findById(activeUser.getId())).thenReturn(Optional.of(activeUser));

        loginService.logoutAll("access-token", userId);

        verify(jwtUtils, times(1)).blacklistToken("access-token");
        verify(refreshTokenService, times(1)).revokeAllUserTokens(activeUser);
    }

    @Test
    @DisplayName("logoutAll - unknown userId throws BadRequestException")
    void logoutAll_unknownUser_throwsBadRequest() {
        UUID unknownId = UUID.randomUUID();
        when(repository.findById(unknownId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> loginService.logoutAll("access-token", unknownId.toString()))
                .isInstanceOf(BadRequestException.class);
    }
}
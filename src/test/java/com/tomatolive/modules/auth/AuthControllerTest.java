package com.tomatolive.modules.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomatolive.common.enums.OtpPurpose;
import com.tomatolive.common.exception.BadRequestException;
import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.util.JwtUtils;
import com.tomatolive.modules.auth.controller.AuthController;
import com.tomatolive.modules.auth.dto.LoginRequest;
import com.tomatolive.modules.auth.dto.LoginResponse;
import com.tomatolive.modules.auth.dto.RefreshTokenResponse;
import com.tomatolive.modules.auth.dto.RegisterRequest;
import com.tomatolive.modules.auth.dto.RegisterResponse;
import com.tomatolive.modules.auth.dto.ResendOtpRequest;
import com.tomatolive.modules.auth.enums.AuthProvider;
import com.tomatolive.modules.auth.enums.Role;
import com.tomatolive.modules.auth.enums.UserStatus;
import com.tomatolive.modules.auth.repository.AuthRepository;
import com.tomatolive.modules.auth.service.login.LoginService;
import com.tomatolive.modules.auth.service.refreshToken.RefreshTokenService;
import com.tomatolive.modules.auth.service.registration.RegistrationService;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import java.util.Date;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(AuthController.class)
@AutoConfigureMockMvc(addFilters = false)
class AuthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @MockitoBean
    private RegistrationService registrationService;

    @MockitoBean
    private LoginService loginService;

    @MockitoBean
    private JwtUtils jwtUtils;

    @MockitoBean
    private AuthRepository authRepository;

    @MockitoBean
    private RefreshTokenService refreshTokenService;

    @Test
    @DisplayName("POST /api/auth/register - valid request returns 201")
    void register_validRequest_returns201() throws Exception {
        RegisterRequest request = new RegisterRequest(
                "Durvesh",
                "durvesh@example.com",
                AuthProvider.LOCAL,
                Role.CUSTOMER,
                "Pass@123"
        );
        RegisterResponse response = new RegisterResponse(
                "Durvesh", "durvesh@example.com", null, UserStatus.INACTIVE
        );

        when(registrationService.registerUser(any(RegisterRequest.class))).thenReturn(response);

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.email").value("durvesh@example.com"));
    }

    @Test
    @DisplayName("POST /api/auth/register - duplicate user returns 409")
    void register_duplicateUser_returns409() throws Exception {
        RegisterRequest request = new RegisterRequest(
                "Durvesh",
                "durvesh@example.com",
                AuthProvider.LOCAL,
                Role.CUSTOMER,
                "Pass@123"
        );

        when(registrationService.registerUser(any(RegisterRequest.class)))
                .thenThrow(new ConflictException("User already exists"));

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("POST /api/auth/send-otp - returns 200")
    void sendOtp_validRequest_returns200() throws Exception {
        ResendOtpRequest request = ResendOtpRequest.builder()
                .identifier("durvesh@example.com")
                .purpose(OtpPurpose.REGISTRATION)
                .build();
        RegisterResponse response = new RegisterResponse(
                "Durvesh", "durvesh@example.com", null, UserStatus.INACTIVE
        );

        when(registrationService.sendOtp(any(ResendOtpRequest.class))).thenReturn(response);

        mockMvc.perform(post("/api/auth/send-otp")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    @DisplayName("POST /api/auth/login - valid credentials returns 200 with tokens")
    void login_validCredentials_returns200() throws Exception {
        LoginRequest request = LoginRequest.builder()
                .loginType("PASSWORD")
                .identifier("durvesh@example.com")
                .secret("Pass@123")
                .build();

        LoginResponse response = LoginResponse.builder()
                .id(UUID.randomUUID().toString())
                .name("Durvesh")
                .email("durvesh@example.com")
                .role(Role.CUSTOMER)
                .accessToken("access-jwt")
                .refreshToken("refresh-jwt")
                .tokenType("Bearer")
                .build();

        when(loginService.loginUser(any(LoginRequest.class), any())).thenReturn(response);

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("access-jwt"))
                .andExpect(jsonPath("$.data.refreshToken").value("refresh-jwt"));
    }

    @Test
    @DisplayName("POST /api/auth/refresh - missing header returns 400")
    void refresh_missingHeader_returns400() throws Exception {
        mockMvc.perform(post("/api/auth/refresh"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("POST /api/auth/refresh - valid header returns 200")
    void refresh_validHeader_returns200() throws Exception {
        RefreshTokenResponse response = new RefreshTokenResponse("new-access", "new-refresh", "Bearer");
        when(loginService.refreshToken(eq("valid-refresh"), any())).thenReturn(response);

        mockMvc.perform(post("/api/auth/refresh")
                        .header("X-Refresh-Token", "valid-refresh"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").value("new-access"));
    }

    @Test
    @DisplayName("POST /api/auth/logout - valid refresh token calls logout and returns 200")
    void logout_validToken_returns200() throws Exception {
        UUID userId = UUID.randomUUID();
        Claims claims = Jwts.claims()
                .subject("durvesh@example.com")
                .add("id", userId.toString())
                .expiration(new Date(System.currentTimeMillis() + 60_000))
                .build();

        when(jwtUtils.extractAllClaims("refresh-token-1")).thenReturn(claims);

        mockMvc.perform(post("/api/auth/logout")
                        .header("X-Refresh-Token", "refresh-token-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        verify(loginService, times(1)).logout("refresh-token-1", userId.toString());
    }

    @Test
    @DisplayName("POST /api/auth/logout-all - missing header returns 401")
    void logoutAll_missingHeader_returns401() throws Exception {
        mockMvc.perform(post("/api/auth/logout-all"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("POST /api/auth/login - bad request from service returns 400")
    void login_badRequest_returns400() throws Exception {
        LoginRequest request = LoginRequest.builder()
                .loginType("OTP")
                .identifier("durvesh@example.com")
                .secret("000000")
                .build();

        when(loginService.loginUser(any(LoginRequest.class), any()))
                .thenThrow(new BadRequestException("INVALID_OTP", "OTP expired"));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }
}
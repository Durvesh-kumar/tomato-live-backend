package com.tomatolive.modules.auth.controller;

import com.tomatolive.common.dto.GlobalApiResponse;
import com.tomatolive.common.dto.RequestContextInfo;
import com.tomatolive.common.exception.BadRequestException;
import com.tomatolive.common.exception.UnauthorizedException;
import com.tomatolive.common.util.JwtUtils;
import com.tomatolive.common.util.RequestContextUtil;
import com.tomatolive.modules.auth.dto.*;
import com.tomatolive.modules.auth.service.login.LoginService;
import com.tomatolive.modules.auth.service.registration.RegistrationService;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

@Slf4j
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Tag(
        name = "Authentication",
        description = "APIs for user registration, OTP dispatch, unified login (Password & OTP verification), token refresh, and session logout."
)
public class AuthController {
    private final RegistrationService registrationService;
    private final LoginService loginService;
    private final JwtUtils jwtUtils;

    @Operation(
            summary = "Register a new user",
            description = "Creates a new user account with the provided details and sends an OTP for verification. " +
                    "To verify the OTP and activate the account, call the unified **POST /api/auth/login** endpoint with `loginType = \"OTP\"`."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Registration successful. OTP has been sent."),
            @ApiResponse(responseCode = "400", description = "Validation error or invalid input (e.g., weak password, missing fields)."),
            @ApiResponse(responseCode = "409", description = "User with this email or phone number already exists.")
    })
    @PostMapping("/register")
    public ResponseEntity<GlobalApiResponse<RegisterResponse>> register(
            @Valid @RequestBody RegisterRequest request
    ) {
        RegisterResponse response = registrationService.registerUser(request);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(
                        GlobalApiResponse.success(
                                HttpStatus.CREATED.value(),
                                "Registration successful. OTP has been sent.",
                                response
                        )
                );
    }

    @Operation(
            summary = "Send or resend OTP",
            description = "Sends a one-time password (OTP) to the user's registered email or mobile number. " +
                    "Once received, use **POST /api/auth/login** with `loginType = \"OTP\"` to verify it—there is no separate `/verify-otp` endpoint."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "OTP has been sent successfully."),
            @ApiResponse(responseCode = "400", description = "Invalid identifier or rate limit exceeded."),
            @ApiResponse(responseCode = "404", description = "User not found.")
    })
    @PostMapping("/send-otp")
    public ResponseEntity<GlobalApiResponse<RegisterResponse>> sendOtp(
            @Valid @RequestBody ResendOtpRequest request
    ) {
        RegisterResponse response = registrationService.sendOtp(request);
        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "OTP has been sent successfully.",
                        response
                )
        );
    }

    @Operation(
            summary = "Unified Login (Password / OTP Verification)",
            description = """
                    Single unified authentication endpoint supporting multiple login strategies.
                    **There is NO separate OTP verification endpoint**—OTP verification is performed directly here.

                    - **Password Login:** Set `loginType` to `PASSWORD` and pass the account password in `secret`.
                    - **OTP Login & Verification:** Set `loginType` to `OTP` and pass the received OTP in `secret`.
                      For inactive users, successful OTP verification automatically activates the account.

                    Returns user details, roles, JWT access token, and refresh token.
                    """
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Login successful. Returns access and refresh tokens."),
            @ApiResponse(responseCode = "400", description = "Invalid loginType, missing fields, or malformed request."),
            @ApiResponse(responseCode = "401", description = "Invalid password, incorrect/expired OTP, or account suspended/locked.")
    })
    @PostMapping("/login")
    public ResponseEntity<GlobalApiResponse<LoginResponse>> login(
            @Valid @RequestBody LoginRequest requestDto,
            HttpServletRequest request
    ) {
        RequestContextInfo response = RequestContextUtil.extract(request);
        String deviceInfo = response.deviceInfo();

        LoginResponse responseDto = loginService.loginUser(requestDto, deviceInfo);

        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Login Successfully!",
                        responseDto
                )
        );
    }

    @Operation(
            summary = "Refresh Access Token",
            description = "Issues a new JWT access token (and refresh token if rotated) using a valid refresh token extracted from the request headers."
    )
    @Parameter(
            name = "X-Refresh-Token",
            in = ParameterIn.HEADER,
            description = "Valid JWT refresh token for the current device session.",
            required = true
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Token refreshed successfully."),
            @ApiResponse(responseCode = "400", description = "Refresh token is missing or blank."),
            @ApiResponse(responseCode = "401", description = "Refresh token is invalid, expired, or revoked.")
    })
    @PostMapping("/refresh")
    public ResponseEntity<GlobalApiResponse<RefreshTokenResponse>> refreshToken(HttpServletRequest request) {
        RequestContextInfo response = RequestContextUtil.extract(request);
        String refreshToken = response.refreshToken();

        if (refreshToken == null || refreshToken.isBlank()) {
            throw new BadRequestException("MISSING_TOKEN", "Refresh token is required.");
        }

        String deviceInfo = response.deviceInfo();
        log.info("RequestContextUtil-extract: {}", refreshToken);

        RefreshTokenResponse responseDto = loginService.refreshToken(refreshToken, deviceInfo);

        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Token refreshed successfully.",
                        responseDto
                )
        );
    }

    @Operation(
            summary = "Logout from current device",
            description = "Invalidates the refresh token for the current device session, logging the user out from this device only."
    )
    @Parameter(
            name = "X-Refresh-Token",
            in = ParameterIn.HEADER,
            description = "Valid JWT refresh token to revoke.",
            required = true
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Logged out successfully."),
            @ApiResponse(responseCode = "401", description = "Missing, invalid, or expired token.")
    })
    @PostMapping("/logout")
    public ResponseEntity<GlobalApiResponse> logout(HttpServletRequest request) {
        RequestContextInfo response = RequestContextUtil.extract(request);
        String refreshToken = response.refreshToken();

        if (refreshToken == null || refreshToken.isBlank()) {
            throw new UnauthorizedException(
                    "MISSING_TOKEN",
                    "Access token is required in Authorization header."
            );
        }

        Claims data = jwtUtils.extractAllClaims(refreshToken);
        String userId = data.get("id", String.class);

        log.info("User: claims={}", data.get("id", String.class));

        loginService.logout(refreshToken, userId);
        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Logged out successfully"
                )
        );
    }

    @Operation(
            summary = "Logout from all devices",
            description = "Revokes all active refresh tokens for the user across every device and session."
    )
    @Parameter(
            name = "X-Refresh-Token",
            in = ParameterIn.HEADER,
            description = "Valid JWT refresh token used to identify the user.",
            required = true
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Logged out from all devices successfully."),
            @ApiResponse(responseCode = "401", description = "Missing, invalid, or expired token.")
    })
    @PostMapping("/logout-all")
    public ResponseEntity<GlobalApiResponse> logoutAll(HttpServletRequest request) {
        String refreshToken = RequestContextUtil.extract(request).refreshToken();

        if (refreshToken == null || refreshToken.isBlank()) {
            throw new UnauthorizedException(
                    "MISSING_TOKEN",
                    "Access token is required in Authorization header."
            );
        }

        Claims data = jwtUtils.extractAllClaims(refreshToken);
        String userId = data.get("id", String.class);

        loginService.logoutAll(refreshToken, userId);
        return ResponseEntity.ok(
                GlobalApiResponse.success(
                        HttpStatus.OK.value(),
                        "Logged out from all devices successfully"
                )
        );
    }
}
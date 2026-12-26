package com.tomatolive.modules.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.tomatolive.common.dto.NotificationEvent;
import com.tomatolive.common.enums.OtpPurpose;
import com.tomatolive.common.exception.BadRequestException;
import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.util.NormalizedIdentifierHelper;
import com.tomatolive.common.util.OtpManager;
import com.tomatolive.common.util.ValidateUserStatus;
import com.tomatolive.modules.auth.dto.RegisterRequest;
import com.tomatolive.modules.auth.dto.RegisterResponse;
import com.tomatolive.modules.auth.dto.ResendOtpRequest;
import com.tomatolive.modules.auth.entity.User;
import com.tomatolive.modules.auth.enums.AuthProvider;
import com.tomatolive.modules.auth.enums.Role;
import com.tomatolive.modules.auth.enums.UserStatus;
import com.tomatolive.modules.auth.repository.AuthRepository;
import java.util.Optional;
import java.util.UUID;

import com.tomatolive.modules.auth.service.registration.impl.RegistrationServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class RegistrationServiceImplTest {

    @Mock
    private NormalizedIdentifierHelper normalizedIdentifierHelper;

    @Mock
    private OtpManager otpManager;

    @Mock
    private AuthRepository repository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private ValidateUserStatus validateUserStatus;

    @InjectMocks
    private RegistrationServiceImpl registrationService;

    @Test
    @DisplayName("registerUser - new user encodes password, sends OTP, saves INACTIVE user")
    void registerUser_newUser_savesAndSendsOtp() {
        RegisterRequest request = new RegisterRequest(
                "Durvesh",
                "durvesh@example.com",
                AuthProvider.LOCAL,
                Role.CUSTOMER,
                "Pass@123"
        );

        NormalizedIdentifierHelper.LookupContext lookup =
                new NormalizedIdentifierHelper.LookupContext("durvesh@example.com", "EMAIL", Optional.empty());

        when(normalizedIdentifierHelper.validateAndLookup("durvesh@example.com")).thenReturn(lookup);
        when(passwordEncoder.encode("Pass@123")).thenReturn("ENC_PASS");
        when(repository.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setId(UUID.randomUUID());
            u.setStatus(UserStatus.INACTIVE);
            return u;
        });

        RegisterResponse response = registrationService.registerUser(request);

        assertThat(response.name()).isEqualTo("Durvesh");
        assertThat(response.email()).isEqualTo("durvesh@example.com");
        assertThat(response.status()).isEqualTo(UserStatus.INACTIVE);
        verify(otpManager, times(1)).generateAndSend(any(NotificationEvent.class));
        verify(repository, times(1)).save(any(User.class));
    }

    @Test
    @DisplayName("registerUser - existing ACTIVE user throws ConflictException")
    void registerUser_existingActiveUser_throwsConflict() {
        RegisterRequest request = new RegisterRequest(
                "Durvesh",
                "durvesh@example.com",
                AuthProvider.LOCAL,
                Role.CUSTOMER,
                "Pass@123"
        );

        User existing = User.builder()
                .id(UUID.randomUUID())
                .email("durvesh@example.com")
                .status(UserStatus.ACTIVE)
                .build();

        NormalizedIdentifierHelper.LookupContext lookup =
                new NormalizedIdentifierHelper.LookupContext("durvesh@example.com", "EMAIL", Optional.of(existing));

        when(normalizedIdentifierHelper.validateAndLookup("durvesh@example.com")).thenReturn(lookup);
        when(passwordEncoder.encode("Pass@123")).thenReturn("ENC_PASS");
        doThrow(new ConflictException("USER_ALREADY_EXISTS", "Already exists"))
                .when(validateUserStatus)
                .validateUserStatusPurpose(UserStatus.ACTIVE, OtpPurpose.REGISTRATION);

        assertThatThrownBy(() -> registrationService.registerUser(request))
                .isInstanceOf(ConflictException.class);
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("sendOtp - existing user triggers OTP generation")
    void sendOtp_validUser_sendsOtp() {
        ResendOtpRequest request = ResendOtpRequest.builder()
                .identifier("durvesh@example.com")
                .purpose(OtpPurpose.REGISTRATION)
                .build();

        User user = User.builder()
                .id(UUID.randomUUID())
                .name("Durvesh")
                .email("durvesh@example.com")
                .status(UserStatus.INACTIVE)
                .build();

        NormalizedIdentifierHelper.LookupContext lookup =
                new NormalizedIdentifierHelper.LookupContext("durvesh@example.com", "EMAIL", Optional.of(user));

        when(normalizedIdentifierHelper.validateAndLookup("durvesh@example.com")).thenReturn(lookup);
        doNothing().when(validateUserStatus).validateUserStatusPurpose(UserStatus.INACTIVE, OtpPurpose.REGISTRATION);

        RegisterResponse response = registrationService.sendOtp(request);

        assertThat(response.email()).isEqualTo("durvesh@example.com");
        verify(otpManager, times(1)).generateAndSend(any(NotificationEvent.class));
    }

    @Test
    @DisplayName("sendOtp - missing user throws BadRequestException")
    void sendOtp_missingUser_throwsBadRequest() {
        ResendOtpRequest request = ResendOtpRequest.builder()
                .identifier("missing@example.com")
                .purpose(OtpPurpose.LOGIN)
                .build();

        NormalizedIdentifierHelper.LookupContext lookup =
                new NormalizedIdentifierHelper.LookupContext("missing@example.com", "EMAIL", Optional.empty());

        when(normalizedIdentifierHelper.validateAndLookup("missing@example.com")).thenReturn(lookup);

        assertThatThrownBy(() -> registrationService.sendOtp(request))
                .isInstanceOf(BadRequestException.class);
    }
}
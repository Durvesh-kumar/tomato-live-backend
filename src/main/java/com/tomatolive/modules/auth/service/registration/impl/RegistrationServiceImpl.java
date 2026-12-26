package com.tomatolive.modules.auth.service.registration.impl;

import com.tomatolive.common.exception.BadRequestException;
import com.tomatolive.common.filter.RequestTrackerFilter;
import com.tomatolive.common.util.NormalizedIdentifierHelper;
import com.tomatolive.common.util.OtpManager;
import com.tomatolive.common.util.ValidateUserStatus;
import com.tomatolive.modules.auth.dto.RegisterRequest;
import com.tomatolive.modules.auth.dto.RegisterResponse;
import com.tomatolive.modules.auth.dto.ResendOtpRequest;
import com.tomatolive.modules.auth.entity.User;
import com.tomatolive.common.enums.OtpPurpose;
import com.tomatolive.modules.auth.helper.AuthNotificationHelper;
import com.tomatolive.modules.auth.repository.AuthRepository;
import com.tomatolive.modules.auth.service.registration.RegistrationService;
import com.tomatolive.common.dto.NotificationEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class RegistrationServiceImpl implements RegistrationService {

    private final NormalizedIdentifierHelper normalizedIdentifierHelper;
    private final OtpManager otpManager;
    private final AuthRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final ValidateUserStatus validateUserStatus;

    @Transactional
    public RegisterResponse registerUser(RegisterRequest request) {
        log.info("Processing user registration");

        // 1. Validate & normalize identifier (Email or Indian Phone) + check DB
        NormalizedIdentifierHelper.LookupContext lookup = normalizedIdentifierHelper.validateAndLookup(request.identifier());
        String identifierType = lookup.identifierType();
        String normalizedIdentifier = lookup.normalizedIdentifier();

        // 2. Encode password for LOCAL provider
        String encodedPassword = passwordEncoder.encode(request.password().trim());

        // 3. Existing user -> delegate via UserStatus OCP policy
        if (lookup.existingUser().isPresent()) {
            User existingUser = lookup.existingUser().get();

            validateUserStatus.validateUserStatusPurpose(existingUser.getStatus(), OtpPurpose.REGISTRATION);

            // 4. New user -> enforce cooldown, generate OTP, save in Redis
            String trackerId = MDC.get(RequestTrackerFilter.MDC_KEY);
            NotificationEvent event = AuthNotificationHelper.buildOtpEvent(
                    normalizedIdentifier,
                    request.name(),
                    trackerId,
                    identifierType
            );
            otpManager.generateAndSend(event);

            existingUser.setPasswordHash(encodedPassword.trim());

            if (request.name() != null && !request.name().isBlank()) {
                existingUser.setName(request.name().trim());
            }
            existingUser.setRole(request.role());

            return mapToResponse(existingUser);
        }

        // 4. New user -> enforce cooldown, generate OTP, save in Redis
        String trackerId = MDC.get(RequestTrackerFilter.MDC_KEY);
        NotificationEvent event = AuthNotificationHelper.buildOtpEvent(
                normalizedIdentifier,
                request.name(),
                trackerId,
                identifierType
        );
        otpManager.generateAndSend(event);

        User user = User.builder()
                .name(request.name())
                .passwordHash(encodedPassword)
                .role(request.role())
                .build();

        if ("EMAIL".equalsIgnoreCase(identifierType)) {
            user.setEmail(request.identifier());
            user.setPhone(null);
        } else {
            user.setPhone(request.identifier());
            user.setEmail(null);
        }

        User savedUser = repository.save(user);
        log.info("Create user Successfully: {}", savedUser);
        return mapToResponse(savedUser);
    }


    @Transactional
    public RegisterResponse sendOtp(ResendOtpRequest request) {
        NormalizedIdentifierHelper.LookupContext lookup = normalizedIdentifierHelper.validateAndLookup(request.identifier());
        String identifier = lookup.normalizedIdentifier();
        String identifierType = lookup.identifierType();

        lookup.existingUser()
                .orElseThrow(() -> new BadRequestException(
                        "USER_NOT_FOUND",
                        "User not found for " + lookup.identifierType().toLowerCase() + ": " + identifier)
                );

        User user = lookup.existingUser().get();

        validateUserStatus.validateUserStatusPurpose(user.getStatus(), request.purpose());

        // 4. New user -> enforce cooldown, generate OTP, save in Redis
        String trackerId = MDC.get(RequestTrackerFilter.MDC_KEY);
        NotificationEvent event = AuthNotificationHelper.buildOtpEvent(
                identifier,
                user.getName(),
                trackerId,
                identifierType
        );

        otpManager.generateAndSend(event);
        return mapToResponse(user);
    }

    private RegisterResponse mapToResponse(User user){
        return new RegisterResponse(
                user.getName(),
                user.getEmail(),
                user.getPhone(),
                user.getStatus()
        );
    }
}

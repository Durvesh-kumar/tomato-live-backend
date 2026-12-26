package com.tomatolive.common.util;

import com.tomatolive.common.enums.OtpPurpose;
import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.common.exception.ForbiddenException;
import com.tomatolive.modules.auth.enums.UserStatus;
import org.springframework.stereotype.Component;

@Component
public class ValidateUserStatus {
    /**
     * Validates whether the user's current status is allowed to receive an OTP
     * for the requested purpose using a single exhaustive switch.
     */
    public void validateUserStatus(UserStatus status){
        // 1. Always block suspended or locked accounts regardless of purpose
        switch (status) {
            case UserStatus.SUSPENDED -> throw new ForbiddenException(
                    "ACCOUNT_SUSPENDED",
                    "Your account is suspended. Please contact support."
            );
            case UserStatus.LOCKED -> throw new ForbiddenException(
                    "ACCOUNT_LOCKED",
                    "Your account is temporarily locked. Please try again later or contact support."
            );
            default -> {
                // ACTIVE and INACTIVE are validated per purpose below
            }
        }
    }

    public void validateUserStatusPurpose(UserStatus status, OtpPurpose purpose) {
        // 1. Always block suspended or locked accounts regardless of purpose
        switch (status) {
            case UserStatus.SUSPENDED -> throw new ForbiddenException(
                    "ACCOUNT_SUSPENDED",
                    "Your account is suspended. Please contact support."
            );
            case UserStatus.LOCKED -> throw new ForbiddenException(
                    "ACCOUNT_LOCKED",
                    "Your account is temporarily locked. Please try again later or contact support."
            );
            default -> {
                // ACTIVE and INACTIVE are validated per purpose below
            }
        }

        // 2. Purpose-specific rules in a single switch
        switch (purpose) {
            case OtpPurpose.REGISTRATION -> {
                if (status == UserStatus.ACTIVE) {
                    throw new ConflictException(
                            "USER_ALREADY_EXISTS",
                            "An active account with this identifier already exists. Please log in."
                    );
                }
            }
            case OtpPurpose.LOGIN -> {
                if (status == UserStatus.INACTIVE) {
                    throw new ForbiddenException(
                            "ACCOUNT_NOT_ACTIVE",
                            "User account is not active. Please complete registration first."
                    );
                }
            }
            case OtpPurpose.PASSWORD_RESET -> {
                if (status == UserStatus.INACTIVE) {
                    throw new ForbiddenException(
                            "ACCOUNT_NOT_ACTIVE",
                            "User account is not active. Please complete registration before resetting your password."
                    );
                }
            }
            case OtpPurpose.ORDER_DELIVERY -> {
                if (status != UserStatus.ACTIVE) {
                    throw new ForbiddenException(
                            "ACCOUNT_NOT_ACTIVE",
                            "Only active accounts can verify order delivery."
                    );
                }
            }
        }
    }
}

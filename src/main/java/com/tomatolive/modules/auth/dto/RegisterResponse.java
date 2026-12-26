package com.tomatolive.modules.auth.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tomatolive.modules.auth.enums.UserStatus;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record RegisterResponse(
        String name,
        String email,          // Optional (agar email se register kiya ho)
        String phone,          // Optional (agar phone se register kiya ho)
        UserStatus status      // INACTIVE by default until OTP is verified
) {
    // Compact constructor to set default status to INACTIVE if not passed
    public RegisterResponse {
        if (status == null) {
            status = UserStatus.INACTIVE;
        }
    }
}
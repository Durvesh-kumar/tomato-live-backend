package com.tomatolive.modules.auth.dto;

import com.tomatolive.common.enums.OtpPurpose;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Builder;

@Builder
public record ResendOtpRequest(

        @NotBlank(message = "Identifier is required!")
        @Size(max = 100, message = "Identifier must not exceed 100 characters.")
        String identifier,

        @NotNull(message = "OTP purpose is required!")
        OtpPurpose purpose
) {
}

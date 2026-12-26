package com.tomatolive.modules.auth.dto;


import jakarta.validation.constraints.NotBlank;
import lombok.Builder;

@Builder
public record LoginRequest(

        @NotBlank(message = "Login type is required!")
        String loginType,

        @NotBlank(message = "Email or mobile number is required!")
        String identifier,

        @NotBlank(message = "Password or OTP is required!")
        String secret
) {}
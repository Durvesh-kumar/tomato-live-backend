package com.tomatolive.modules.auth.dto;

import com.tomatolive.modules.auth.enums.AuthProvider;
import com.tomatolive.modules.auth.enums.Role;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record RegisterRequest(
        @NotBlank(message = "Username is required!")
        String name,

        @NotBlank(message = "Email or Phone number is required!")
        String identifier,

        @NotNull(message = "Auth provider is required")
        AuthProvider authProvider,

        @NotNull(message = "User Role is required")
        Role role,

        @NotBlank(message = "Password is required!")
        @Pattern(
                regexp = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[@$!%*?&])[A-Za-z\\d@$!%*?&]{6,}$",
                message = "Password must contain at least 6 characters, one uppercase letter, one lowercase letter, one number, and one special character."
        )
        String password
) {}

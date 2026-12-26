package com.tomatolive.modules.auth.dto;


import com.tomatolive.modules.auth.enums.Role;
import lombok.Builder;

import java.util.UUID;

@Builder
public record LoginResponse(
        String id,
        String name,
        String email,
        String phone,
        Role role,
        String accessToken,
        String refreshToken,
        String tokenType
) { }

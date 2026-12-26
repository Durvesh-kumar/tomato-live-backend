package com.tomatolive.modules.auth.dto;

public record RefreshTokenResponse (
        String accessToken,
        String refreshToken,
        String tokenType
){
    // Convenience constructor that defaults tokenType to "Bearer"
    public RefreshTokenResponse(
            String accessToken,
            String refreshToken
    ){
        this(accessToken, refreshToken, "Bearer");
    }
}

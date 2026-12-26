package com.tomatolive.modules.auth.service.login;

import com.tomatolive.modules.auth.dto.LoginRequest;
import com.tomatolive.modules.auth.dto.LoginResponse;
import com.tomatolive.modules.auth.dto.RefreshTokenRequest;
import com.tomatolive.modules.auth.dto.RefreshTokenResponse;
import org.springframework.transaction.annotation.Transactional;

public interface LoginService {
    LoginResponse loginUser(LoginRequest request, String deviceInfo);

    @Transactional(readOnly = true)
    RefreshTokenResponse refreshToken(String refreshToken, String deviceInfo);

    void logout(String accessToken, String userId);

    void logoutAll(String accessToken, String userId);
}

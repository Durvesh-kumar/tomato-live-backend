package com.tomatolive.modules.auth.service.login;

import com.tomatolive.modules.auth.dto.LoginRequest;
import com.tomatolive.modules.auth.dto.LoginResponse;
import com.tomatolive.modules.auth.entity.User;

public interface LoginStrategy {
    boolean supports(String loginType); // e.g. "OPT", "PASSWORD", "GOOGLE"
    User authenticate(User user, LoginRequest request);
}

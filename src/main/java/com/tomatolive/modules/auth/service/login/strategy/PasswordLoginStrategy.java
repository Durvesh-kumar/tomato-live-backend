package com.tomatolive.modules.auth.service.login.strategy;

import com.tomatolive.common.exception.BadRequestException;
import com.tomatolive.common.exception.ConflictException;
import com.tomatolive.modules.auth.dto.LoginRequest;
import com.tomatolive.modules.auth.entity.User;
import com.tomatolive.modules.auth.enums.UserStatus;
import com.tomatolive.modules.auth.service.login.LoginStrategy;
import com.tomatolive.modules.auth.service.refreshToken.RefreshTokenService;
import lombok.AllArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component("PASSWORD")
@AllArgsConstructor
public class PasswordLoginStrategy implements LoginStrategy {
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokenService;

    @Override
    public boolean supports(String loginType){
        return "PASSWORD".equalsIgnoreCase(loginType);
    }

    @Override
    public User authenticate(User existUser, LoginRequest request){

        if(existUser.getStatus().equals(UserStatus.INACTIVE)){
            throw new BadRequestException("Account is not verified yet.");
        }

        String rowPassword = request.secret().trim();

        if(rowPassword.isBlank()){
            throw new BadRequestException("Password is required!");
        }

        if(!passwordEncoder.matches(rowPassword, existUser.getPasswordHash())){
            throw new ConflictException("Invalid credentials.");
        }

        return existUser;

    }
}

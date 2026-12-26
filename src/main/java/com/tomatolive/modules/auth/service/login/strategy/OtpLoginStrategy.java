package com.tomatolive.modules.auth.service.login.strategy;
import com.tomatolive.common.exception.BadRequestException;
import com.tomatolive.common.util.OtpManager;
import com.tomatolive.modules.auth.dto.LoginRequest;
import com.tomatolive.modules.auth.entity.User;
import com.tomatolive.modules.auth.enums.UserStatus;
import com.tomatolive.modules.auth.repository.AuthRepository;
import com.tomatolive.modules.auth.service.login.LoginStrategy;
import lombok.AllArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component("OTP")
@AllArgsConstructor
public class OtpLoginStrategy implements LoginStrategy {
    private final OtpManager otpManager;
    private final AuthRepository repository;

    @Override
    public boolean supports(String loginType){
        return "OTP".equalsIgnoreCase(loginType);
    }

    @Override
    @Transactional
    public User authenticate(User existUser, LoginRequest requestDto){

        String otp = requestDto.secret().trim();

        if(otp.isBlank()){
            throw new BadRequestException("OTP is required!");
        }

        otpManager.verify(requestDto.identifier(), otp);

        if(existUser.getStatus().equals(UserStatus.INACTIVE)){
            existUser.setStatus(UserStatus.ACTIVE);
            repository.save(existUser);
        }

        return existUser;
    }

}
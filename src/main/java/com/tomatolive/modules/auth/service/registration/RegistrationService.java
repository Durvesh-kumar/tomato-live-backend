package com.tomatolive.modules.auth.service.registration;

import com.tomatolive.modules.auth.dto.RegisterRequest;
import com.tomatolive.modules.auth.dto.RegisterResponse;
import com.tomatolive.modules.auth.dto.ResendOtpRequest;

public interface RegistrationService {
    RegisterResponse registerUser(RegisterRequest registerRequestDto);

    RegisterResponse sendOtp(ResendOtpRequest resendOtpDto);
}

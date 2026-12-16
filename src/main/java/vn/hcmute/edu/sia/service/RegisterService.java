package vn.hcmute.edu.sia.service;
import java.util.UUID;
import vn.hcmute.edu.sia.dto.request.RegisterRequest;
import vn.hcmute.edu.sia.dto.response.RegistrationOtpResponse;

public interface RegisterService {
    RegistrationOtpResponse startRegistration(RegisterRequest request);
    RegistrationOtpResponse resendRegistrationOtp(String email, UUID registrationId);
    void verifyRegistrationOtp(String email, UUID registrationId, String otp);
}

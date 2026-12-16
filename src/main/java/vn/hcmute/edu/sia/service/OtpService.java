package vn.hcmute.edu.sia.service;

import java.util.UUID;

import vn.hcmute.edu.sia.dto.internal.IssuedOtp;
import vn.hcmute.edu.sia.dto.internal.PendingRegistration;
import vn.hcmute.edu.sia.dto.internal.OtpVerificationResult;
import vn.hcmute.edu.sia.enums.OtpDeliveryStatus;
import vn.hcmute.edu.sia.enums.OtpPurpose;

public interface OtpService {
    IssuedOtp issueOtp(String email, OtpPurpose purpose);
    IssuedOtp issueRegistrationOtp(PendingRegistration registration, UUID expectedId);
    OtpVerificationResult verifyRegistrationOtp(String email, UUID registrationId, String otp);
    OtpDeliveryStatus sendOtp(IssuedOtp otp);
    void reserveForgotPasswordCooldown(String email);
    OtpVerificationResult verifyOtp(String email, OtpPurpose purpose, String otp);
    void invalidateOtp(String email, OtpPurpose purpose);
}

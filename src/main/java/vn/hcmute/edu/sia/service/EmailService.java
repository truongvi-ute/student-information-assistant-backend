package vn.hcmute.edu.sia.service;

import vn.hcmute.edu.sia.enums.OtpDeliveryStatus;
import vn.hcmute.edu.sia.enums.OtpPurpose;

public interface EmailService {
    OtpDeliveryStatus sendOtp(String recipientEmail, String otp, OtpPurpose purpose);
}

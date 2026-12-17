package vn.hcmute.edu.sia.dto.response;

import java.util.UUID;
import vn.hcmute.edu.sia.enums.OtpDeliveryStatus;

public record RegistrationOtpResponse(
        String message,
        long resendAvailableInSeconds,
        OtpDeliveryStatus deliveryStatus,
        UUID registrationId,
        long registrationExpiresInSeconds,
        long otpExpiresInSeconds,
        long lockRemainingSeconds,
        boolean resumed
) {}

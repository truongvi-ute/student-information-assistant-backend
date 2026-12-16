package vn.hcmute.edu.sia.repository;

import java.time.Duration;
import java.util.UUID;

import vn.hcmute.edu.sia.dto.internal.IssuedOtp;
import vn.hcmute.edu.sia.dto.internal.PendingRegistration;
import vn.hcmute.edu.sia.dto.internal.OtpVerificationResult;
import vn.hcmute.edu.sia.enums.OtpPurpose;

public interface OtpRepository {
    enum IssueStatus { ISSUED, LOCKED, COOLDOWN, DUPLICATE }

    IssueStatus issue(IssuedOtp otp, Duration ttl, Duration cooldown,
                      UUID expectedId, PendingRegistration newRegistration);
    OtpVerificationResult verify(String email, OtpPurpose purpose, String code,
                                 Duration attemptsWindow, int maxAttempts, Duration lockTtl, UUID registrationId);
    void deleteIfCurrent(IssuedOtp otp);
    void deleteOtp(String email, OtpPurpose purpose);
    Duration getResendCooldownRemaining(String email, OtpPurpose purpose);
    Duration getVerificationLockRemaining(String email, OtpPurpose purpose);
}

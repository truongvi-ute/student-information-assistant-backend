package vn.hcmute.edu.sia.repository;

import java.util.Optional;
import java.util.UUID;

import vn.hcmute.edu.sia.dto.internal.PendingRegistration;

public interface PendingRegistrationRepository {
    Optional<PendingRegistration> findByEmail(String email);
    RemainingTime getRemainingTime(String email, UUID registrationId);

    record RemainingTime(long registrationSeconds, long otpSeconds, long resendSeconds, long lockSeconds) {}
}

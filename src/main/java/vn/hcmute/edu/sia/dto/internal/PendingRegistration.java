package vn.hcmute.edu.sia.dto.internal;

import java.util.UUID;

public record PendingRegistration(
        UUID registrationId,
        String fullName,
        String email,
        String passwordHash,
        UUID majorId,
        UUID educationSystemId,
        UUID cohortId,
        String academicContext) {
}

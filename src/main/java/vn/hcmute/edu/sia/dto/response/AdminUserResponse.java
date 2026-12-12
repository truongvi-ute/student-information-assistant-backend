package vn.hcmute.edu.sia.dto.response;

import java.time.Instant;
import java.util.UUID;

import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;

public record AdminUserResponse(
        UUID id,
        String fullName,
        String email,
        AccountRole role,
        AccountAccessStatus status,
        boolean mustChangePassword,
        Instant createdAt,
        String majorName,
        String educationSystemName,
        String cohortName,
        String departmentName,
        String phoneNumber,
        String note
) {
}

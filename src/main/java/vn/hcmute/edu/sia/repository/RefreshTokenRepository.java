package vn.hcmute.edu.sia.repository;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

public interface RefreshTokenRepository {
    boolean create(
            String tokenHash,
            UUID accountId,
            String familyId,
            String passwordHash,
            long absoluteExpirationMillis,
            Duration idleTtl,
            Duration absoluteTtl
    );

    Optional<RefreshTokenRecord> find(String tokenHash);

    RotationResult rotate(
            String oldTokenHash,
            String newTokenHash,
            RefreshTokenRecord currentToken,
            String passwordHash,
            Duration newTokenTtl,
            long nowMillis
    );

    boolean isFamilyActive(String familyId, String passwordHash);

    void revokeFamily(String familyId);

    void revokeAllForAccount(UUID accountId);

    enum RotationResult {
        ROTATED,
        REUSED,
        INVALID
    }

    record RefreshTokenRecord(
            UUID accountId,
            String familyId,
            long absoluteExpirationMillis,
            boolean used
    ) {
    }
}

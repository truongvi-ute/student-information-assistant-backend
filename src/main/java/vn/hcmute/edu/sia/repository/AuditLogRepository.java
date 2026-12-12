package vn.hcmute.edu.sia.repository;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import lombok.RequiredArgsConstructor;

@Repository
@RequiredArgsConstructor
public class AuditLogRepository {
    private final JdbcTemplate jdbcTemplate;

    public void logAccountAction(UUID actorId, String action, UUID accountId) {
        jdbcTemplate.update("""
                INSERT INTO audit_logs (actor_user_id, action, entity_type, entity_id)
                VALUES (?, ?, 'ACCOUNT', ?)
                """, actorId, action, accountId);
    }
}

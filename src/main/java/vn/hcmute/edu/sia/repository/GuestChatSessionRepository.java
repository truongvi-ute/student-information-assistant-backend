package vn.hcmute.edu.sia.repository;

import java.time.Duration;
import java.util.Optional;
import vn.hcmute.edu.sia.dto.internal.GuestChatSession;

public interface GuestChatSessionRepository {
    void save(String sessionId, GuestChatSession session, Duration ttl);

    Optional<GuestChatSession> findBySessionId(String sessionId);

    void deleteBySessionId(String sessionId);
}

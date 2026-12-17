package vn.hcmute.edu.sia.repository;

import java.time.Duration;
import java.util.Optional;
import vn.hcmute.edu.sia.dto.internal.GuestChatSession;

public interface GuestChatSessionRepository {
    void save(String sessionId, GuestChatSession session, Duration ttl);

    Optional<GuestChatSession> findBySessionId(String sessionId);

    boolean tryLockTurn(String sessionId, String turnId);

    boolean saveTurn(String sessionId, String turnId, GuestChatSession session, Duration ttl);

    void unlockTurn(String sessionId, String turnId);

    void deleteBySessionId(String sessionId);
}

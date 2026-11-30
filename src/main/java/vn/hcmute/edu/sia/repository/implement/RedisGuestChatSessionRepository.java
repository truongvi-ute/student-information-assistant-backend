package vn.hcmute.edu.sia.repository.implement;

import java.time.Duration;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import vn.hcmute.edu.sia.dto.internal.GuestChatSession;
import vn.hcmute.edu.sia.repository.GuestChatSessionRepository;

@Repository
public class RedisGuestChatSessionRepository implements GuestChatSessionRepository {

    private static final String KEY_PREFIX = "guest:chat:session:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisGuestChatSessionRepository(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public void save(String sessionId, GuestChatSession session, Duration ttl) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("Guest session ID must not be blank");
        }
        if (session == null) {
            throw new IllegalArgumentException("Guest session must not be null");
        }
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("Guest session TTL must be positive");
        }

        try {
            String json = objectMapper.writeValueAsString(session);
            redisTemplate.opsForValue().set(sessionKey(sessionId), json, ttl);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to serialize guest chat session", e);
        }
    }

    @Override
    public Optional<GuestChatSession> findBySessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }

        String json = redisTemplate.opsForValue().get(sessionKey(sessionId));
        if (json == null) {
            return Optional.empty();
        }

        try {
            GuestChatSession session = objectMapper.readValue(json, GuestChatSession.class);
            return Optional.of(session);
        } catch (JacksonException e) {
            throw new IllegalStateException("Failed to deserialize guest chat session", e);
        }
    }

    @Override
    public void deleteBySessionId(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        redisTemplate.delete(sessionKey(sessionId));
    }

    private String sessionKey(String sessionId) {
        return KEY_PREFIX + sessionId.strip();
    }
}

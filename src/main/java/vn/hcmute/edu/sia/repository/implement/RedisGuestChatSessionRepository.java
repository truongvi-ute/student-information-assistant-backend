package vn.hcmute.edu.sia.repository.implement;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import vn.hcmute.edu.sia.dto.internal.GuestChatSession;
import vn.hcmute.edu.sia.repository.GuestChatSessionRepository;

@Repository
public class RedisGuestChatSessionRepository implements GuestChatSessionRepository {

    private static final String KEY_PREFIX = "guest:chat:session:";
    private static final String LOCK_PREFIX = "guest:chat:turn:";
    private static final Duration TURN_LOCK_TTL = Duration.ofMinutes(2);

    // Phản hồi đến muộn không được ghi đè lượt mới hoặc khôi phục phiên đã hết hạn.
    private static final DefaultRedisScript<Long> SAVE_TURN = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            if redis.call('SET', KEYS[2], ARGV[2], 'XX', 'PX', ARGV[3]) then return 1 end
            return 0
            """, Long.class);

    private static final DefaultRedisScript<Long> UNLOCK_TURN = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]) end
            return 0
            """, Long.class);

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

        redisTemplate.opsForValue().set(sessionKey(sessionId), serialize(session), ttl);
    }

    private String serialize(GuestChatSession session) {
        try {
            return objectMapper.writeValueAsString(session);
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
    public boolean tryLockTurn(String sessionId, String turnId) {
        return Boolean.TRUE.equals(redisTemplate.opsForValue()
                .setIfAbsent(LOCK_PREFIX + sessionId, turnId, TURN_LOCK_TTL));
    }

    @Override
    public boolean saveTurn(String sessionId, String turnId, GuestChatSession session, Duration ttl) {
        return Long.valueOf(1).equals(redisTemplate.execute(SAVE_TURN,
                List.of(LOCK_PREFIX + sessionId, sessionKey(sessionId)),
                turnId, serialize(session), Long.toString(ttl.toMillis())));
    }

    @Override
    public void unlockTurn(String sessionId, String turnId) {
        redisTemplate.execute(UNLOCK_TURN, List.of(LOCK_PREFIX + sessionId), turnId);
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

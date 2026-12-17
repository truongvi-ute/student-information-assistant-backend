package vn.hcmute.edu.sia.repository.implement;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Repository;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import vn.hcmute.edu.sia.dto.internal.PendingRegistration;
import vn.hcmute.edu.sia.exception.RegistrationUnavailableException;
import vn.hcmute.edu.sia.repository.PendingRegistrationRepository;

import static vn.hcmute.edu.sia.enums.OtpPurpose.REGISTER;
import static vn.hcmute.edu.sia.repository.implement.RedisOtpRepository.pendingRegistrationKey;

@Repository
public class RedisPendingRegistrationRepository implements PendingRegistrationRepository {

    private static final DefaultRedisScript<List> REMAINING_SCRIPT = new DefaultRedisScript<>("""
            local pending = redis.call('GET', KEYS[1])
            if not pending or cjson.decode(pending).registrationId ~= ARGV[1] then return {} end
            local function seconds(key)
                return math.max(0, math.ceil(redis.call('PTTL', key) / 1000))
            end
            return {seconds(KEYS[1]), seconds(KEYS[2]), seconds(KEYS[3]), seconds(KEYS[4])}
            """, List.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisPendingRegistrationRepository(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    @Override
    public Optional<PendingRegistration> findByEmail(String email) {

        String json = redisTemplate.opsForValue()
                .get(pendingRegistrationKey(email));

        if (json == null) {
            return Optional.empty();
        }

        try {
            PendingRegistration pendingRegistration =
                    objectMapper.readValue(
                            json,
                            PendingRegistration.class
                    );

            return Optional.of(pendingRegistration);

        } catch (JacksonException  e) {
            throw new IllegalStateException(
                    "Failed to deserialize pending registration",
                    e
            );
        }
    }

    @Override
    public RemainingTime getRemainingTime(String email, UUID registrationId) {
        List<?> values = redisTemplate.execute(REMAINING_SCRIPT, List.of(
                pendingRegistrationKey(email), RedisOtpRepository.otpKey(email, REGISTER),
                RedisOtpRepository.resendKey(email, REGISTER), RedisOtpRepository.lockKey(email, REGISTER)
        ), registrationId.toString());
        if (values == null || values.isEmpty()) {
            throw new RegistrationUnavailableException();
        }
        return new RemainingTime((long) values.get(0), (long) values.get(1),
                (long) values.get(2), (long) values.get(3));
    }
}

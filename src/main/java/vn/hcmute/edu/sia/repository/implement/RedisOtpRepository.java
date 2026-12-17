package vn.hcmute.edu.sia.repository.implement;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.ObjectMapper;
import vn.hcmute.edu.sia.exception.RegistrationUnavailableException;
import vn.hcmute.edu.sia.dto.internal.IssuedOtp;
import vn.hcmute.edu.sia.dto.internal.PendingRegistration;
import vn.hcmute.edu.sia.dto.internal.OtpVerificationResult;
import vn.hcmute.edu.sia.enums.OtpPurpose;
import vn.hcmute.edu.sia.enums.OtpVerificationStatus;
import vn.hcmute.edu.sia.repository.OtpRepository;
import vn.hcmute.edu.sia.util.EmailNormalizer;

@Repository
public class RedisOtpRepository implements OtpRepository {

    private static final Duration PENDING_REGISTRATION_TTL = Duration.ofMinutes(10);

    // Kiểm tra lượt cũ và thay thông tin đăng ký cùng lúc với cấp OTP.
    private static final DefaultRedisScript<String> ISSUE_SCRIPT = new DefaultRedisScript<>("""
            local ttl = tonumber(ARGV[3])
            if KEYS[4] and ARGV[5] ~= '' then
                local pending = redis.call('GET', KEYS[4])
                if not pending or cjson.decode(pending).registrationId ~= ARGV[5] then return 'STALE' end
                if ARGV[6] == '' then
                    ttl = math.min(ttl, redis.call('PTTL', KEYS[4]))
                    if ttl <= 0 then return 'STALE' end
                end
            end
            if redis.call('EXISTS', KEYS[3]) == 1 then return 'LOCKED' end
            if redis.call('EXISTS', KEYS[2]) == 1 then return 'COOLDOWN' end
            local previous = redis.call('GET', KEYS[1])
            if ARGV[1] == '' then
                redis.call('DEL', KEYS[1])
            else
                if previous and string.sub(previous, 1, 6) == ARGV[1] then return 'DUPLICATE' end
                redis.call('SET', KEYS[1], ARGV[1] .. ':' .. ARGV[2], 'PX', ttl)
            end
            if KEYS[4] and ARGV[6] ~= '' then
                redis.call('SET', KEYS[4], ARGV[6], 'EX', ARGV[7])
            end
            redis.call('SET', KEYS[2], '1', 'EX', ARGV[4])
            return 'ISSUED'
            """, String.class);

    // Chỉ hủy đúng lần cấp bị từ chối, kể cả khi hai lần cấp có cùng 6 chữ số.
    private static final DefaultRedisScript<Long> DELETE_CURRENT_SCRIPT = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    // Chỉ giữ các lần nhập sai trong 5 phút gần nhất, kể cả khi người dùng gửi lại mã.
    private static final DefaultRedisScript<Long> VERIFY_SCRIPT = new DefaultRedisScript<>("""
            if KEYS[4] then
                local pending = redis.call('GET', KEYS[4])
                if not pending or cjson.decode(pending).registrationId ~= ARGV[6] then return -2 end
            end
            local remaining = redis.call('PTTL', KEYS[3])
            if remaining >= 0 then return math.max(1, math.ceil(remaining / 1000)) end
            local stored = redis.call('GET', KEYS[1])
            if stored and string.sub(stored, 1, 6) == ARGV[1] then
                redis.call('DEL', KEYS[1], KEYS[2])
                if KEYS[4] then redis.call('DEL', KEYS[4]) end
                return -1
            end
            local time = redis.call('TIME')
            local now = time[1] * 1000 + math.floor(time[2] / 1000)
            redis.call('ZREMRANGEBYSCORE', KEYS[2], '-inf', now - ARGV[2])
            local attempts = redis.call('ZCARD', KEYS[2]) + 1
            if attempts >= tonumber(ARGV[3]) then
                redis.call('SET', KEYS[3], '1', 'EX', ARGV[4])
                redis.call('DEL', KEYS[2])
                return tonumber(ARGV[4])
            end
            redis.call('ZADD', KEYS[2], now, ARGV[5])
            redis.call('PEXPIRE', KEYS[2], ARGV[2])
            return 0
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public RedisOtpRepository(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.redisTemplate = redisTemplate;
    }

    @Override
    public IssueStatus issue(IssuedOtp otp, Duration ttl, Duration cooldown,
                      UUID expectedId, PendingRegistration newRegistration) {
        String email = otp.email();
        OtpPurpose purpose = otp.purpose();
        if (purpose == OtpPurpose.REGISTER && expectedId == null && newRegistration == null) {
            throw new RegistrationUnavailableException();
        }
        String status = redisTemplate.execute(ISSUE_SCRIPT,
                otpKeys(email, purpose, resendKey(email, purpose)),
                otp.code(), otp.requestId(), String.valueOf(ttl.toMillis()), String.valueOf(cooldown.toSeconds()),
                expectedId == null ? "" : expectedId.toString(),
                newRegistration == null ? "" : objectMapper.writeValueAsString(newRegistration),
                String.valueOf(PENDING_REGISTRATION_TTL.toSeconds()));
        if ("STALE".equals(status)) {
            throw new RegistrationUnavailableException();
        }
        return IssueStatus.valueOf(status);
    }

    @Override
    public OtpVerificationResult verify(String email, OtpPurpose purpose, String code,
                                        Duration attemptsWindow, int maxAttempts, Duration lockTtl, UUID registrationId) {
        long result = redisTemplate.execute(VERIFY_SCRIPT,
                otpKeys(email, purpose, failedAttemptsKey(email, purpose)),
                code, String.valueOf(attemptsWindow.toMillis()), String.valueOf(maxAttempts),
                String.valueOf(lockTtl.toSeconds()), UUID.randomUUID().toString(),
                registrationId == null ? "" : registrationId.toString());

        if (result == -2) {
            throw new RegistrationUnavailableException();
        }

        if (result > 0) {
            return new OtpVerificationResult(OtpVerificationStatus.LOCKED, result);
        }
        return new OtpVerificationResult(
                result == -1 ? OtpVerificationStatus.VERIFIED : OtpVerificationStatus.INVALID, 0);
    }

    @Override
    public void deleteIfCurrent(IssuedOtp otp) {
        redisTemplate.execute(DELETE_CURRENT_SCRIPT, List.of(otpKey(otp.email(), otp.purpose())),
                otp.code() + ":" + otp.requestId());
    }

    @Override
    public void deleteOtp(String email, OtpPurpose purpose) {
        redisTemplate.delete(otpKey(email, purpose));
    }

    @Override
    public Duration getResendCooldownRemaining(String email, OtpPurpose purpose) {
        return getRemainingTtl(resendKey(email, purpose));
    }

    @Override
    public Duration getVerificationLockRemaining(String email, OtpPurpose purpose) {
        return getRemainingTtl(lockKey(email, purpose));
    }

    private List<String> otpKeys(String email, OtpPurpose purpose, String counterKey) {
        List<String> keys = new ArrayList<>(List.of(otpKey(email, purpose), counterKey, lockKey(email, purpose)));
        if (purpose == OtpPurpose.REGISTER) {
            keys.add(pendingRegistrationKey(email));
        }
        return keys;
    }

    static String pendingRegistrationKey(String email) {
        return "register:pending:" + EmailNormalizer.normalize(email);
    }

    static String otpKey(String email, OtpPurpose purpose) {
        return "otp:%s:%s".formatted(purpose.name().toLowerCase(), EmailNormalizer.normalize(email));
    }
    static String resendKey(String email, OtpPurpose purpose) {
        return "otp:resend:%s:%s".formatted(purpose.name().toLowerCase(), EmailNormalizer.normalize(email));
    }
    private String failedAttemptsKey (String email, OtpPurpose purpose){
        return "otp:failures:%s:%s".formatted(purpose.name().toLowerCase(), EmailNormalizer.normalize(email));
    }
    static String lockKey(String email, OtpPurpose purpose) {
        return "otp:lock:%s:%s".formatted(purpose.name().toLowerCase(), EmailNormalizer.normalize(email));
    }
    private Duration getRemainingTtl(String key) {
        Long remainingMillis = redisTemplate.getExpire(key, TimeUnit.MILLISECONDS);

        if (remainingMillis == null || remainingMillis <= 0) {
            return Duration.ZERO;
        }

        return Duration.ofSeconds((remainingMillis + 999) / 1000);
    }
}

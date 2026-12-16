package vn.hcmute.edu.sia.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import tools.jackson.databind.ObjectMapper;
import vn.hcmute.edu.sia.dto.internal.IssuedOtp;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.OtpDeliveryStatus;
import vn.hcmute.edu.sia.enums.OtpPurpose;
import vn.hcmute.edu.sia.enums.OtpVerificationStatus;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.OtpRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(PostgresTestSchemaExtension.class)
@SpringBootTest(properties = "spring.data.redis.database=14")
class OtpIntegrationTest {

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestSchemaExtension::getSchemaUrl);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.username", PostgresTestSchemaExtension::getUsername);
        registry.add("spring.datasource.password", PostgresTestSchemaExtension::getPassword);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired private WebApplicationContext context;
    @Autowired private OtpService otpService;
    @Autowired private OtpRepository repository;
    @Autowired private AccountRepository accounts;
    @Autowired private StringRedisTemplate redis;
    @Autowired private ObjectMapper mapper;
    @Autowired private PasswordEncoder passwordEncoder;
    @MockitoBean private EmailService mail;

    private UUID registrationId;

    private final String email = UUID.randomUUID() + "@example.com";
    private final AtomicReference<String> code = new AtomicReference<>();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        delivery(OtpDeliveryStatus.ACCEPTED);
    }

    private void delivery(OtpDeliveryStatus result) {
        doAnswer(invocation -> {
            code.set(invocation.getArgument(1));
            return result;
        }).when(mail).sendOtp(anyString(), anyString(), any());
    }

    @Test
    void registerAndVerifyOnceThenRejectDuplicateEmail() throws Exception {
        register().andExpect(status().isAccepted())
                .andExpect(jsonPath("$.deliveryStatus").value("ACCEPTED"))
                .andExpect(jsonPath("$.resendAvailableInSeconds").value(greaterThan(0)));
        assertThat(code.get()).matches("[0-9]{6}");
        assertThat(redis.getExpire("otp:register:" + email)).isBetween(170L, 180L);
        request("register/resend-otp", email).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.resendAvailableInSeconds").value(greaterThan(0)));
        verifyCode("register", code.get()).andExpect(status().isCreated());
        assertThat(accounts.existsByEmail(email)).isTrue();
        assertThat(redis.hasKey("otp:register:" + email)).isFalse();
        register().andExpect(status().isConflict());
        verify(mail).sendOtp(email, code.get(), OtpPurpose.REGISTER);
    }

    @Test
    void rejectedResendInvalidatesBothCodesAndPreservesCooldown() throws Exception {
        register().andExpect(status().isAccepted());
        String previous = code.get();
        redis.delete("otp:resend:register:" + email);
        delivery(OtpDeliveryStatus.REJECTED);
        request("register/resend-otp", email).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.deliveryStatus").value("REJECTED"))
                .andExpect(jsonPath("$.resendAvailableInSeconds").value(greaterThan(0)));
        assertThat(redis.hasKey("otp:failures:register:" + email)).isFalse();
        verifyCode("register", previous).andExpect(status().isBadRequest());
        verifyCode("register", code.get()).andExpect(status().isBadRequest());
        request("register/resend-otp", email).andExpect(status().isTooManyRequests());
        assertThat(accounts.existsByEmail(email)).isFalse();
    }

    @Test
    void unconfirmedDeliveryKeepsOnlyNewCodeAndDoesNotRetry() throws Exception {
        register().andExpect(status().isAccepted());
        String previous = code.get();
        redis.delete("otp:resend:register:" + email);
        delivery(OtpDeliveryStatus.UNKNOWN);
        request("register/resend-otp", email).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.deliveryStatus").value("UNKNOWN"));
        verifyCode("register", previous).andExpect(status().isBadRequest());
        verifyCode("register", code.get()).andExpect(status().isCreated());
        verify(mail, times(2)).sendOtp(eq(email), anyString(), eq(OtpPurpose.REGISTER));
        assertThat(redis.hasKey("otp:failures:register:" + email)).isFalse();
    }

    @Test
    void failedAttemptsIncludeMalformedAndExpiredCodesAcrossResends() throws Exception {
        register().andExpect(status().isAccepted());
        redis.delete("otp:register:" + email);
        verifyCode("register", code.get()).andExpect(status().isBadRequest());
        for (String malformed : List.of("abcd12", "12345", "")) {
            verifyCode("register", malformed).andExpect(status().isBadRequest());
        }
        redis.delete("otp:resend:register:" + email);
        request("register/resend-otp", email).andExpect(status().isAccepted());
        verifyCode("register", "1234567").andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.lockRemainingSeconds").value(300));
        verifyCode("register", code.get()).andExpect(status().isTooManyRequests());
        request("register/resend-otp", email).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.lockRemainingSeconds").value(greaterThan(0)));
        assertThat(redis.getExpire("otp:lock:register:" + email)).isBetween(290L, 300L);
        verify(mail, times(2)).sendOtp(eq(email), anyString(), eq(OtpPurpose.REGISTER));
    }

    @ParameterizedTest
    @EnumSource(OtpDeliveryStatus.class)
    void forgotPasswordIsNeutralForActiveBlockedAndUnknownEmail(OtpDeliveryStatus result) throws Exception {
        delivery(result);
        String blocked = UUID.randomUUID() + "@example.com";
        String missing = UUID.randomUUID() + "@example.com";
        accounts.save(new Account("Active", email, "hashed", AccountRole.STUDENT, AccountAccessStatus.ACTIVE, false));
        accounts.save(new Account("Blocked", blocked, "hashed", AccountRole.STUDENT, AccountAccessStatus.BLOCKED, false));

        String response = request("forgot-password", email).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.deliveryStatus").doesNotExist()).andReturn().getResponse().getContentAsString();
        for (String other : List.of(blocked, missing)) {
            request("forgot-password", other).andExpect(status().isAccepted()).andExpect(content().string(response));
            assertThat(redis.hasKey("otp:forgot_password:" + other)).isFalse();
        }
        for (String address : List.of(email, blocked, missing)) {
            request("forgot-password/resend-otp", address).andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.resendAvailableInSeconds").value(greaterThan(0)));
        }
        verify(mail).sendOtp(email, code.get(), OtpPurpose.FORGOT_PASSWORD);
        verifyNoMoreInteractions(mail);
        if (result == OtpDeliveryStatus.REJECTED) {
            verifyCode("forgot-password", code.get()).andExpect(status().isBadRequest());
        } else {
            verifyCode("forgot-password", code.get()).andExpect(status().isOk())
                    .andExpect(jsonPath("$.resetToken").isNotEmpty());
        }
    }

    @Test
    void samePasswordReturnsSpecificCodeAndAllowsRetryWithTheSameResetToken() throws Exception {
        String hash = passwordEncoder.encode("OldPass123");
        accounts.save(new Account("Student", email, hash, AccountRole.STUDENT, AccountAccessStatus.ACTIVE, false));
        request("forgot-password", email).andExpect(status().isAccepted());
        var verified = verifyCode("forgot-password", code.get()).andExpect(status().isOk());
        String token = mapper.readTree(verified.andReturn().getResponse().getContentAsString()).get("resetToken").asString();

        mvc.perform(post("/api/auth/reset-password").contentType("application/json").content("""
                {"resetToken":"%s","newPassword":"OldPass123","confirmPassword":"OldPass123"}
                """.formatted(token)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("PASSWORD_UNCHANGED"));
        assertThat(accounts.findByEmail(email).orElseThrow().getPasswordHash()).isEqualTo(hash);

        mvc.perform(post("/api/auth/reset-password").contentType("application/json").content("""
                {"resetToken":"%s","newPassword":"NewPass123","confirmPassword":"NewPass123"}
                """.formatted(token)))
                .andExpect(status().isOk());
        assertThat(passwordEncoder.matches("NewPass123", accounts.findByEmail(email).orElseThrow().getPasswordHash())).isTrue();
    }

    @Test
    void expiredResetSessionReturnsSpecificCodeAndDoesNotChangePassword() throws Exception {
        accounts.save(new Account("Student", email, "old-hash", AccountRole.STUDENT, AccountAccessStatus.ACTIVE, false));
        request("forgot-password", email).andExpect(status().isAccepted());
        var verified = verifyCode("forgot-password", code.get()).andExpect(status().isOk());
        String token = mapper.readTree(verified.andReturn().getResponse().getContentAsString()).get("resetToken").asString();
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(token.getBytes(StandardCharsets.UTF_8));
        assertThat(redis.delete("password-reset:token:" + HexFormat.of().formatHex(digest))).isTrue();

        mvc.perform(post("/api/auth/reset-password").contentType("application/json").content("""
                {"resetToken":"%s","newPassword":"NewPass123","confirmPassword":"NewPass123"}
                """.formatted(token)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("RESET_TOKEN_INVALID_OR_EXPIRED"));
        assertThat(accounts.findByEmail(email).orElseThrow().getPasswordHash()).isEqualTo("old-hash");
    }

    @Test
    void concurrentInvalidAttemptsAreCountedIndividually() throws Exception {
        register().andExpect(status().isAccepted());
        for (int i = 0; i < 3; i++) {
            otpService.verifyRegistrationOtp(email, registrationId, "wrong");
        }
        assertThat(concurrent(() -> otpService.verifyRegistrationOtp(email, registrationId, "wrong").status()))
                .containsExactlyInAnyOrder(OtpVerificationStatus.INVALID, OtpVerificationStatus.LOCKED);
    }

    @Test
    void oldAttemptsExpireIndividuallyAndLockExpires() {
        String failures = "otp:failures:forgot_password:" + email;
        redis.opsForZSet().add(failures, "expired", 1);
        redis.expire(failures, Duration.ofMinutes(5));
        for (int i = 0; i < 4; i++) {
            assertThat(otpService.verifyOtp(email, OtpPurpose.FORGOT_PASSWORD, "invalid").status())
                    .isEqualTo(OtpVerificationStatus.INVALID);
        }
        assertThat(redis.opsForZSet().size(failures)).isEqualTo(4L);
        assertThat(otpService.verifyOtp(email, OtpPurpose.FORGOT_PASSWORD, null).status())
                .isEqualTo(OtpVerificationStatus.LOCKED);
        redis.delete("otp:lock:forgot_password:" + email);
        IssuedOtp otp = otpService.issueOtp(email, OtpPurpose.FORGOT_PASSWORD);
        assertThat(otpService.verifyOtp(email, otp.purpose(), otp.code()).status())
                .isEqualTo(OtpVerificationStatus.VERIFIED);
    }

    @Test
    void pendingRegistrationMustStillExistAndEmailMustRemainAvailable() throws Exception {
        register().andExpect(status().isAccepted());
        redis.delete("otp:resend:register:" + email);
        accounts.save(new Account("New account", email, "hashed", AccountRole.STUDENT, AccountAccessStatus.ACTIVE, false));
        request("register/resend-otp", email).andExpect(status().isConflict());
        redis.delete("register:pending:" + email);
        verifyCode("register", code.get()).andExpect(status().isConflict());
        verify(mail).sendOtp(email, code.get(), OtpPurpose.REGISTER);
    }

    @Test
    void concurrentResendsSendOneNewEmail() throws Exception {
        register().andExpect(status().isAccepted());
        redis.delete("otp:resend:register:" + email);
        assertThat(concurrent(() -> request("register/resend-otp", email).andReturn().getResponse().getStatus()))
                .containsExactlyInAnyOrder(202, 429);
        verify(mail, times(2)).sendOtp(eq(email), anyString(), eq(OtpPurpose.REGISTER));
    }

    @Test
    void concurrentVerificationConsumesOtpOnlyOnce() throws Exception {
        IssuedOtp otp = otpService.issueOtp(email, OtpPurpose.FORGOT_PASSWORD);
        assertThat(concurrent(() -> otpService.verifyOtp(email, otp.purpose(), otp.code()).status()))
                .containsExactlyInAnyOrder(OtpVerificationStatus.VERIFIED, OtpVerificationStatus.INVALID);
    }

    @Test
    void delayedRejectionCannotInvalidateLaterIssueEvenWithSameDigits() throws Exception {
        register().andExpect(status().isAccepted());
        String stored = redis.opsForValue().get("otp:register:" + email);
        IssuedOtp old = new IssuedOtp(email, OtpPurpose.REGISTER, code.get(), stored.substring(7));
        redis.delete("otp:resend:register:" + email);
        redis.delete("otp:register:" + email);
        IssuedOtp current = new IssuedOtp(email, old.purpose(), old.code(), UUID.randomUUID().toString());
        repository.issue(current, Duration.ofMinutes(3), Duration.ofMinutes(1), registrationId, null);
        delivery(OtpDeliveryStatus.REJECTED);
        otpService.sendOtp(old);
        assertThat(otpService.verifyOtp(email, OtpPurpose.FORGOT_PASSWORD, old.code()).status())
                .isEqualTo(OtpVerificationStatus.INVALID);
        assertThat(otpService.verifyRegistrationOtp(email, registrationId, current.code()).status())
                .isEqualTo(OtpVerificationStatus.VERIFIED);
    }

    @Test
    void unchangedRegistrationResumesWithoutSendingOrExtendingTimers() throws Exception {
        register().andExpect(status().isAccepted()).andExpect(jsonPath("$.resumed").value(false));
        redis.expire("register:pending:" + email, Duration.ofSeconds(110));
        redis.expire("otp:register:" + email, Duration.ofSeconds(70));
        redis.expire("otp:resend:register:" + email, Duration.ofSeconds(30));
        submit("Nguyen An", "Test1234", registrationId).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.resumed").value(true))
                .andExpect(jsonPath("$.registrationId").value(registrationId.toString()))
                .andExpect(jsonPath("$.deliveryStatus").doesNotExist())
                .andExpect(jsonPath("$.registrationExpiresInSeconds").value(lessThanOrEqualTo(110)))
                .andExpect(jsonPath("$.otpExpiresInSeconds").value(lessThanOrEqualTo(70)))
                .andExpect(jsonPath("$.resendAvailableInSeconds").value(lessThanOrEqualTo(30)));
        redis.delete("otp:resend:register:" + email);
        submit("Nguyen An", "Test1234", registrationId).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.resumed").value(true))
                .andExpect(jsonPath("$.resendAvailableInSeconds").value(0));
        verify(mail).sendOtp(email, code.get(), OtpPurpose.REGISTER);
        verifyCode("register", code.get()).andExpect(status().isCreated());
        assertThat(redis.hasKey("register:pending:" + email)).isFalse();
    }

    @Test
    void changedDetailsRespectCooldownAndInvalidateTheOldTab() throws Exception {
        register().andExpect(status().isAccepted());
        String oldCode = code.get();
        UUID oldId = registrationId;
        submit("Other Name", "Test1234", oldId).andExpect(status().isTooManyRequests());
        submit("Nguyen An", "NewPass123", oldId).andExpect(status().isTooManyRequests());
        submit("Nguyen An", "Test1234", null).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.registrationId").doesNotExist());
        submit("Nguyen An", "Test1234", oldId).andExpect(jsonPath("$.resumed").value(true));
        redis.delete("otp:resend:register:" + email);
        ResultActions replacement = submit("Nguyen An", "NewPass123", oldId).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.resumed").value(false));
        UUID newId = idOf(replacement);
        assertThat(newId).isNotEqualTo(oldId);
        assertThat(code.get()).isNotEqualTo(oldCode);
        verifyCode("register", code.get()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REGISTRATION_UNAVAILABLE"));
        request("register/resend-otp", email).andExpect(status().isConflict());
        submit("Nguyen An", "Test1234", oldId).andExpect(status().isConflict());
        assertThat(redis.hasKey("otp:failures:register:" + email)).isFalse();
        registrationId = newId;
        verifyCode("register", oldCode).andExpect(status().isBadRequest());
        verifyCode("register", code.get()).andExpect(status().isCreated());
        assertThat(passwordEncoder.matches("NewPass123", accounts.findByEmail(email).orElseThrow().getPasswordHash())).isTrue();
        verify(mail, times(2)).sendOtp(eq(email), anyString(), eq(OtpPurpose.REGISTER));
    }

    @Test
    void expiredCodeCanBeResentButExpiredRegistrationCannotBeResumed() throws Exception {
        register().andExpect(status().isAccepted());
        redis.delete("otp:register:" + email);
        redis.delete("otp:resend:register:" + email);
        redis.expire("register:pending:" + email, Duration.ofSeconds(90));
        submit("Nguyen An", "Test1234", registrationId).andExpect(jsonPath("$.otpExpiresInSeconds").value(0));
        request("register/resend-otp", email).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.registrationId").value(registrationId.toString()))
                .andExpect(jsonPath("$.otpExpiresInSeconds").value(lessThanOrEqualTo(90)));
        assertThat(redis.getExpire("register:pending:" + email)).isBetween(80L, 90L);
        assertThat(redis.getExpire("otp:register:" + email)).isBetween(80L, 90L);
        redis.delete("register:pending:" + email);
        submit("Nguyen An", "Test1234", registrationId).andExpect(status().isConflict());
        verifyCode("register", code.get()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REGISTRATION_UNAVAILABLE"));
        request("register/resend-otp", email).andExpect(status().isConflict());
        assertThat(accounts.existsByEmail(email)).isFalse();
    }

    @Test
    void missingIdOrDifferentEmailCannotUsePendingRegistration() throws Exception {
        register().andExpect(status().isAccepted());
        request("register/resend-otp", "other@example.com").andExpect(status().isConflict());
        UUID current = registrationId;
        registrationId = null;
        request("register/resend-otp", email).andExpect(status().isBadRequest());
        verifyCode("register", code.get()).andExpect(status().isBadRequest());
        registrationId = current;
        verifyCode("register", code.get()).andExpect(status().isCreated());
    }

    @Test
    void onlyOneConcurrentReplacementCanUseOriginalRegistration() throws Exception {
        register().andExpect(status().isAccepted());
        redis.delete("otp:resend:register:" + email);
        var results = concurrent(() -> submit("New Name", "Test1234", registrationId));
        assertThat(results).extracting(r -> r.andReturn().getResponse().getStatus()).containsExactlyInAnyOrder(202, 409);
        registrationId = idOf(results.stream().filter(r -> r.andReturn().getResponse().getStatus() == 202).findFirst().orElseThrow());
        verifyCode("register", code.get()).andExpect(status().isCreated());
        assertThat(accounts.findByEmail(email).orElseThrow().getFullName()).isEqualTo("New Name");
        verify(mail, times(2)).sendOtp(eq(email), anyString(), eq(OtpPurpose.REGISTER));
    }

    @Test
    void concurrentRegistrationVerificationCreatesOnlyOneAccount() throws Exception {
        register().andExpect(status().isAccepted());
        assertThat(concurrent(() -> verifyCode("register", code.get()).andReturn().getResponse().getStatus()))
                .containsExactlyInAnyOrder(201, 409);
        assertThat(accounts.existsByEmail(email)).isTrue();
        assertThat(redis.hasKey("register:pending:" + email)).isFalse();
    }

    @Test
    void returningToRegistrationCannotBypassVerificationLock() throws Exception {
        register().andExpect(status().isAccepted());
        for (int i = 0; i < 4; i++) {
            verifyCode("register", "wrong").andExpect(status().isBadRequest());
        }
        redis.delete("otp:resend:register:" + email);
        ResultActions replacement = submit("New Name", "Test1234", registrationId).andExpect(status().isAccepted());
        registrationId = idOf(replacement);
        verifyCode("register", "wrong").andExpect(status().isTooManyRequests());
        submit("New Name", "Test1234", registrationId).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.resumed").value(true))
                .andExpect(jsonPath("$.lockRemainingSeconds").value(greaterThan(0)));
        redis.delete("otp:resend:register:" + email);
        submit("Other Name", "Test1234", registrationId).andExpect(status().isTooManyRequests());
        submit("Other Name", "Test1234", null).andExpect(status().isTooManyRequests());
        verify(mail, times(2)).sendOtp(eq(email), anyString(), eq(OtpPurpose.REGISTER));
    }

    @Test
    void rejectedFirstDeliveryCanRetryWithoutCreatingAnotherRegistration() throws Exception {
        delivery(OtpDeliveryStatus.REJECTED);
        ResultActions failed = submit("Nguyen An", "Test1234", null).andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.otpExpiresInSeconds").value(0));
        registrationId = idOf(failed);
        request("register/resend-otp", email).andExpect(status().isTooManyRequests());
        redis.delete("otp:resend:register:" + email);
        delivery(OtpDeliveryStatus.ACCEPTED);
        request("register/resend-otp", email).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.registrationId").value(registrationId.toString()));
        verifyCode("register", code.get()).andExpect(status().isCreated());
    }

    private ResultActions register() throws Exception {
        ResultActions result = submit("Nguyen An", "Test1234", null);
        if (result.andReturn().getResponse().getStatus() == 202) {
            registrationId = idOf(result);
        }
        return result;
    }

    private UUID idOf(ResultActions result) throws Exception {
        return UUID.fromString(mapper.readTree(result.andReturn().getResponse().getContentAsString())
                .get("registrationId").asString());
    }

    private ResultActions submit(String name, String password, UUID id) throws Exception {
        return mvc.perform(post("/api/auth/register").contentType("application/json").content("""
                {"fullName":"%s","email":"%s","password":"%s"%s}
                """.formatted(name, email, password, idField(id))));
    }

    private String idField(UUID id) {
        return id == null ? "" : ",\"registrationId\":\"" + id + "\"";
    }

    private ResultActions request(String path, String address) throws Exception {
        String extra = path.startsWith("register/") ? idField(registrationId) : "";
        return mvc.perform(post("/api/auth/" + path).contentType("application/json")
                .content("{\"email\":\"" + address + "\"" + extra + "}"));
    }

    private ResultActions verifyCode(String path, String value) throws Exception {
        String extra = path.equals("register") ? idField(registrationId) : "";
        return mvc.perform(post("/api/auth/" + path + "/verify-otp").contentType("application/json")
                .content("{\"email\":\"" + email + "\",\"otp\":\"" + value + "\"" + extra + "}"));
    }

    private <T> List<T> concurrent(Callable<T> task) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        Callable<T> start = () -> {
            barrier.await(5, TimeUnit.SECONDS);
            return task.call();
        };
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(start);
            var second = executor.submit(start);
            return List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
        }
    }
}

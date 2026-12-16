package vn.hcmute.edu.sia.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import vn.hcmute.edu.sia.dto.internal.OtpVerificationResult;
import vn.hcmute.edu.sia.dto.request.ForgotPasswordRequest;
import vn.hcmute.edu.sia.dto.request.ResetPasswordRequest;
import vn.hcmute.edu.sia.dto.request.VerifyForgotPasswordOtpRequest;
import vn.hcmute.edu.sia.dto.response.ForgotPasswordOtpVerificationResponse;
import vn.hcmute.edu.sia.dto.response.ForgotPasswordResponse;
import vn.hcmute.edu.sia.dto.response.PasswordResetResponse;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.OtpPurpose;
import vn.hcmute.edu.sia.exception.InvalidResetTokenException;
import vn.hcmute.edu.sia.enums.OtpVerificationStatus;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.PasswordResetTokenRepository;
import vn.hcmute.edu.sia.security.ChatSessionRegistry;
import vn.hcmute.edu.sia.service.implement.ForgotPasswordServiceImpl;

class ForgotPasswordServiceImplTest {

    private AccountRepository accountRepository;
    private PasswordResetTokenRepository passwordResetTokenRepository;
    private OtpService otpService;
    private PasswordEncoder passwordEncoder;
    private ChatSessionRegistry chatSessions;
    private ForgotPasswordServiceImpl forgotPasswordService;

    @BeforeEach
    void setUp() {
        accountRepository = mock(AccountRepository.class);
        passwordResetTokenRepository = mock(PasswordResetTokenRepository.class);
        otpService = mock(OtpService.class);
        passwordEncoder = new BCryptPasswordEncoder();
        chatSessions = mock(ChatSessionRegistry.class);

        forgotPasswordService = new ForgotPasswordServiceImpl(
                accountRepository,
                passwordResetTokenRepository,
                otpService,
                passwordEncoder,
                chatSessions
        );
    }

    @Test
    void startAndResendForgotPassword_UnknownEmail_ReturnsGenericResponseWithoutIssuingOtp() {
        when(accountRepository.findByEmail("missing@hcmute.edu.vn")).thenReturn(Optional.empty());

        ForgotPasswordResponse startResponse = forgotPasswordService.startForgotPassword(
                new ForgotPasswordRequest("missing@hcmute.edu.vn")
        );
        ForgotPasswordResponse resendResponse = forgotPasswordService.resendForgotPasswordOtp(
                "missing@hcmute.edu.vn"
        );

        assertNotNull(startResponse.message());
        assertNotNull(resendResponse.message());
        verify(otpService, times(2)).reserveForgotPasswordCooldown("missing@hcmute.edu.vn");
        verify(otpService, never()).issueOtp(any(), any());
        verify(otpService, never()).sendOtp(any());
    }

    @Test
    void verifyForgotPasswordOtp_ValidOtp_SavesSha256HashAndReturnsRawToken() throws Exception {
        Account account = new Account(
                "Student",
                "student@hcmute.edu.vn",
                passwordEncoder.encode("OldPass1"),
                AccountRole.STUDENT,
                AccountAccessStatus.ACTIVE,
                false
        );
        when(accountRepository.findByEmail("student@hcmute.edu.vn")).thenReturn(Optional.of(account));
        when(otpService.verifyOtp("student@hcmute.edu.vn", OtpPurpose.FORGOT_PASSWORD, "654321"))
                .thenReturn(new OtpVerificationResult(OtpVerificationStatus.VERIFIED, 0));

        ForgotPasswordOtpVerificationResponse response = forgotPasswordService.verifyForgotPasswordOtp(
                new VerifyForgotPasswordOtpRequest("  STUDENT@hcmute.edu.vn ", "654321")
        );

        ArgumentCaptor<String> savedHashCaptor = ArgumentCaptor.forClass(String.class);
        verify(passwordResetTokenRepository).save(
                savedHashCaptor.capture(),
                eq("student@hcmute.edu.vn"),
                any()
        );

        String savedHash = savedHashCaptor.getValue();
        String expectedHash = sha256Hex(response.resetToken());
        assertEquals(expectedHash, savedHash);
        assertEquals(64, savedHash.length());
        assertNotEquals(response.resetToken(), savedHash);
    }

    @Test
    void resetPassword_ValidToken_UsesHashedTokenUpdatesPasswordAndRevokesSessions() throws Exception {
        UUID accountId = UUID.randomUUID();
        Account account = new Account(
                "Advisor",
                "advisor@hcmute.edu.vn",
                passwordEncoder.encode("OldPass1"),
                AccountRole.ADVISOR,
                AccountAccessStatus.ACTIVE,
                true
        );
        ReflectionTestUtils.setField(account, "id", accountId);

        String rawToken = "raw-reset-token-value";
        String expectedHash = sha256Hex(rawToken);
        when(passwordResetTokenRepository.findEmailByToken(expectedHash))
                .thenReturn(Optional.of("advisor@hcmute.edu.vn"));
        when(accountRepository.findByEmail("advisor@hcmute.edu.vn"))
                .thenReturn(Optional.of(account));

        PasswordResetResponse response = forgotPasswordService.resetPassword(
                new ResetPasswordRequest(rawToken, "NewPass123", "NewPass123")
        );

        assertEquals("Password has been reset. Please login again.", response.message());
        assertTrue(passwordEncoder.matches("NewPass123", account.getPasswordHash()));
        assertFalse(account.isPasswordChangeRequired());
        verify(accountRepository).save(account);
        verify(chatSessions).closeAfterCommit(accountId, account.getPasswordHash());
        verify(passwordResetTokenRepository).delete(expectedHash);
        verify(otpService).invalidateOtp("advisor@hcmute.edu.vn", OtpPurpose.FORGOT_PASSWORD);
    }

    @Test
    void resetPassword_AccountBlockedAfterOtp_RejectsReset() throws Exception {
        Account account = new Account("Student", "student@example.com", "old-hash",
                AccountRole.STUDENT, AccountAccessStatus.BLOCKED, false);
        when(passwordResetTokenRepository.findEmailByToken(sha256Hex("reset-token")))
                .thenReturn(Optional.of(account.getEmail()));
        when(accountRepository.findByEmail(account.getEmail())).thenReturn(Optional.of(account));

        assertThrows(InvalidResetTokenException.class, () -> forgotPasswordService.resetPassword(
                new ResetPasswordRequest("reset-token", "NewPass123", "NewPass123")
        ));
        verify(accountRepository, never()).save(any());
        verifyNoInteractions(chatSessions);
        assertEquals("old-hash", account.getPasswordHash());
    }

    private static String sha256Hex(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }
}

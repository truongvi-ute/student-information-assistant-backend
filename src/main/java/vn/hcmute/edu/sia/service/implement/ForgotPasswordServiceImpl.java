package vn.hcmute.edu.sia.service.implement;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.hcmute.edu.sia.dto.internal.IssuedOtp;
import vn.hcmute.edu.sia.dto.internal.OtpVerificationResult;
import vn.hcmute.edu.sia.dto.request.ForgotPasswordRequest;
import vn.hcmute.edu.sia.dto.request.ResetPasswordRequest;
import vn.hcmute.edu.sia.dto.request.VerifyForgotPasswordOtpRequest;
import vn.hcmute.edu.sia.dto.response.ForgotPasswordOtpVerificationResponse;
import vn.hcmute.edu.sia.dto.response.ForgotPasswordResponse;
import vn.hcmute.edu.sia.dto.response.PasswordResetResponse;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.enums.OtpPurpose;
import vn.hcmute.edu.sia.enums.OtpVerificationStatus;
import vn.hcmute.edu.sia.exception.InvalidResetTokenException;
import vn.hcmute.edu.sia.exception.PasswordUnchangedException;
import vn.hcmute.edu.sia.exception.OtpVerificationLockedException;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.PasswordResetTokenRepository;
import vn.hcmute.edu.sia.security.ChatSessionRegistry;
import vn.hcmute.edu.sia.service.ForgotPasswordService;
import vn.hcmute.edu.sia.service.OtpService;
import vn.hcmute.edu.sia.validation.PasswordPolicy;
import vn.hcmute.edu.sia.util.EmailNormalizer;

@Service
public class ForgotPasswordServiceImpl implements ForgotPasswordService {

    private static final Duration RESET_TOKEN_TTL = Duration.ofMinutes(10);
    private static final int RESET_TOKEN_BYTES = 32;
    private static final Duration RESEND_COOLDOWN = Duration.ofMinutes(1);

    private final AccountRepository accountRepository;
    private final PasswordResetTokenRepository passwordResetTokenRepository;
    private final OtpService otpService;
    private final PasswordEncoder passwordEncoder;
    private final SecureRandom secureRandom;
    private final ChatSessionRegistry chatSessions;

    public ForgotPasswordServiceImpl(
            AccountRepository accountRepository,
            PasswordResetTokenRepository passwordResetTokenRepository,
            OtpService otpService,
            PasswordEncoder passwordEncoder,
            ChatSessionRegistry chatSessions
    ) {
        this.accountRepository = accountRepository;
        this.passwordResetTokenRepository = passwordResetTokenRepository;
        this.otpService = otpService;
        this.passwordEncoder = passwordEncoder;
        this.chatSessions = chatSessions;
        this.secureRandom = new SecureRandom();
    }

    @Override
    public ForgotPasswordResponse startForgotPassword(ForgotPasswordRequest request) {
        return sendForgotPasswordOtp(EmailNormalizer.normalize(request.email()));
    }

    @Override
    public ForgotPasswordResponse resendForgotPasswordOtp(String email) {
        return sendForgotPasswordOtp(EmailNormalizer.normalize(email));
    }

    private ForgotPasswordResponse sendForgotPasswordOtp(String email) {
        if (accountRepository.findByEmail(email).filter(Account::isActive).isPresent()) {
            IssuedOtp otp = otpService.issueOtp(email, OtpPurpose.FORGOT_PASSWORD);
            otpService.sendOtp(otp);
        } else {
            otpService.reserveForgotPasswordCooldown(email);
        }

        return new ForgotPasswordResponse(
                "If an account exists for this email, please check your inbox for a password reset OTP.",
                RESEND_COOLDOWN.toSeconds()
        );
    }

    @Override
    public ForgotPasswordOtpVerificationResponse verifyForgotPasswordOtp(
            VerifyForgotPasswordOtpRequest request
    ) {
        String email = EmailNormalizer.normalize(request.email());

        boolean active = accountRepository.findByEmail(email).filter(Account::isActive).isPresent();
        OtpVerificationResult otpResult = otpService.verifyOtp(
                email, OtpPurpose.FORGOT_PASSWORD, active ? request.otp() : null
        );

        if (otpResult.status() == OtpVerificationStatus.LOCKED) {
            throw new OtpVerificationLockedException(
                    "OTP verification is temporarily locked.",
                    otpResult.lockRemainingSeconds()
            );
        }

        if (!active || otpResult.status() == OtpVerificationStatus.INVALID) {
            throw new IllegalArgumentException(
                    "OTP is invalid or expired."
            );
        }

        String resetToken = generateResetToken();

        passwordResetTokenRepository.save(
                hashResetToken(resetToken),
                email,
                RESET_TOKEN_TTL
        );

        return new ForgotPasswordOtpVerificationResponse(
                "OTP verified.",
                resetToken
        );
    }

    @Override
    @Transactional
    public PasswordResetResponse resetPassword(ResetPasswordRequest request) {
        String newPassword = request.newPassword();
        PasswordPolicy.validate(newPassword);

        if (!newPassword.equals(request.confirmPassword())) {
            throw new IllegalArgumentException(
                    "Confirm password does not match."
            );
        }

        String hashedResetToken = hashResetToken(request.resetToken());

        String email = passwordResetTokenRepository
                .findEmailByToken(hashedResetToken)
                .orElseThrow(InvalidResetTokenException::new);

        Account account = accountRepository
                .findByEmail(email)
                .filter(Account::isActive)
                .orElseThrow(InvalidResetTokenException::new);

        if (passwordEncoder.matches(newPassword, account.getPasswordHash())) {
            throw new PasswordUnchangedException();
        }

        String passwordHash = passwordEncoder.encode(newPassword);
        account.resetPassword(passwordHash);

        accountRepository.save(account);
        chatSessions.closeAfterCommit(account.getId(), passwordHash);
        passwordResetTokenRepository.delete(hashedResetToken);
        otpService.invalidateOtp(email, OtpPurpose.FORGOT_PASSWORD);

        return new PasswordResetResponse(
                "Password has been reset. Please login again."
        );
    }

    private String hashResetToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new InvalidResetTokenException();
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private String generateResetToken() {
        byte[] bytes = new byte[RESET_TOKEN_BYTES];
        secureRandom.nextBytes(bytes);

        return Base64
                .getUrlEncoder()
                .withoutPadding()
                .encodeToString(bytes);
    }
}

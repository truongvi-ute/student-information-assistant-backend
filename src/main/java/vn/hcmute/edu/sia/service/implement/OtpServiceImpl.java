package vn.hcmute.edu.sia.service.implement;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Service;

import vn.hcmute.edu.sia.dto.internal.IssuedOtp;
import vn.hcmute.edu.sia.dto.internal.PendingRegistration;
import vn.hcmute.edu.sia.dto.internal.OtpVerificationResult;
import vn.hcmute.edu.sia.enums.OtpDeliveryStatus;
import vn.hcmute.edu.sia.enums.OtpPurpose;
import vn.hcmute.edu.sia.exception.OtpResendCooldownException;
import vn.hcmute.edu.sia.exception.OtpVerificationLockedException;
import vn.hcmute.edu.sia.repository.OtpRepository;
import vn.hcmute.edu.sia.repository.OtpRepository.IssueStatus;
import vn.hcmute.edu.sia.service.EmailService;
import vn.hcmute.edu.sia.service.OtpService;

@Service
public class OtpServiceImpl implements OtpService {

    private static final Duration OTP_TTL = Duration.ofMinutes(3);
    private static final Duration RESEND_COOLDOWN = Duration.ofMinutes(1);
    private static final Duration FAILED_ATTEMPTS_TTL = Duration.ofMinutes(5);
    private static final Duration VERIFICATION_LOCK_TTL = Duration.ofMinutes(5);
    private static final int MAX_FAILED_ATTEMPTS = 5;

    private final OtpRepository otpRepository;
    private final EmailService emailService;
    private final SecureRandom secureRandom = new SecureRandom();

    public OtpServiceImpl(OtpRepository otpRepository, EmailService emailService) {
        this.otpRepository = otpRepository;
        this.emailService = emailService;
    }

    @Override
    public IssuedOtp issueOtp(String email, OtpPurpose purpose) {
        return issueOtp(email, purpose, null, null);
    }

    @Override
    public IssuedOtp issueRegistrationOtp(PendingRegistration registration, UUID expectedId) {
        boolean resend = registration.registrationId().equals(expectedId);
        return issueOtp(registration.email(), OtpPurpose.REGISTER, expectedId, resend ? null : registration);
    }

    private IssuedOtp issueOtp(String email, OtpPurpose purpose, UUID expectedId, PendingRegistration newRegistration) {
        IssuedOtp otp;
        do {
            String code = String.format(Locale.ROOT, "%06d", secureRandom.nextInt(1_000_000));
            otp = new IssuedOtp(email, purpose, code, UUID.randomUUID().toString());
        } while (reserve(otp, expectedId, newRegistration) == IssueStatus.DUPLICATE);
        return otp;
    }

    @Override
    public void reserveForgotPasswordCooldown(String email) {
        // Áp dụng cùng thời gian chờ cho email không đủ điều kiện mà không tạo mã.
        reserve(new IssuedOtp(email, OtpPurpose.FORGOT_PASSWORD, "", ""), null, null);
    }

    private IssueStatus reserve(IssuedOtp otp, UUID expectedId, PendingRegistration newRegistration) {
        IssueStatus status = otpRepository.issue(otp, OTP_TTL, RESEND_COOLDOWN, expectedId, newRegistration);
        if (status == IssueStatus.LOCKED) {
            Duration remaining = otpRepository.getVerificationLockRemaining(otp.email(), otp.purpose());
            throw new OtpVerificationLockedException("OTP verification is temporarily locked.", remaining.toSeconds());
        }
        if (status == IssueStatus.COOLDOWN) {
            throw new OtpResendCooldownException(otpRepository.getResendCooldownRemaining(otp.email(), otp.purpose()).toSeconds());
        }
        return status;
    }

    @Override
    public OtpDeliveryStatus sendOtp(IssuedOtp otp) {
        OtpDeliveryStatus status = emailService.sendOtp(otp.email(), otp.code(), otp.purpose());
        if (status == OtpDeliveryStatus.REJECTED) {
            otpRepository.deleteIfCurrent(otp);
        }
        return status;
    }

    @Override
    public OtpVerificationResult verifyOtp(String email, OtpPurpose purpose, String otp) {
        return verifyOtp(email, purpose, otp, null);
    }

    @Override
    public OtpVerificationResult verifyRegistrationOtp(String email, UUID registrationId, String otp) {
        return verifyOtp(email, OtpPurpose.REGISTER, otp, registrationId);
    }

    private OtpVerificationResult verifyOtp(String email, OtpPurpose purpose, String otp, UUID registrationId) {
        String code = otp != null && otp.matches("[0-9]{6}") ? otp : "";
        return otpRepository.verify(email, purpose, code,
                FAILED_ATTEMPTS_TTL, MAX_FAILED_ATTEMPTS, VERIFICATION_LOCK_TTL, registrationId);
    }

    @Override
    public void invalidateOtp(String email, OtpPurpose purpose) {
        otpRepository.deleteOtp(email, purpose);
    }
}

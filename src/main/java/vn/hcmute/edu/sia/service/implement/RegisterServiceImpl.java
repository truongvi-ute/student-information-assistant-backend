package vn.hcmute.edu.sia.service.implement;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import vn.hcmute.edu.sia.util.EmailNormalizer;
import vn.hcmute.edu.sia.validation.PasswordPolicy;
import java.time.Duration;
import java.util.UUID;
import org.springframework.stereotype.Service;

import vn.hcmute.edu.sia.dto.internal.OtpVerificationResult;
import vn.hcmute.edu.sia.dto.internal.PendingRegistration;
import vn.hcmute.edu.sia.dto.request.RegisterRequest;
import vn.hcmute.edu.sia.dto.response.RegistrationOtpResponse;
import vn.hcmute.edu.sia.enums.OtpPurpose;
import vn.hcmute.edu.sia.enums.OtpVerificationStatus;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.CatalogStatus;
import vn.hcmute.edu.sia.exception.OtpVerificationLockedException;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.PendingRegistrationRepository;
import vn.hcmute.edu.sia.repository.MajorRepository;
import vn.hcmute.edu.sia.repository.CohortRepository;
import vn.hcmute.edu.sia.repository.EducationSystemRepository;
import vn.hcmute.edu.sia.repository.StudentProfileRepository;
import vn.hcmute.edu.sia.service.EmailService;
import vn.hcmute.edu.sia.service.OtpService;
import vn.hcmute.edu.sia.service.RegisterService;
import vn.hcmute.edu.sia.entity.EducationSystem;
import vn.hcmute.edu.sia.entity.Major;
import vn.hcmute.edu.sia.entity.Cohort;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.StudentProfile;
@Service
public class RegisterServiceImpl implements RegisterService {

    private static final Duration PENDING_REGISTRATION_TTL = Duration.ofMinutes(10);

    private final AccountRepository accountRepository;
    private final PendingRegistrationRepository pendingRegistrationRepository;
    private final MajorRepository majorRepository;
    private final EducationSystemRepository educationSystemRepository;
    private final CohortRepository cohortRepository;
    private final StudentProfileRepository studentProfileRepository;
    private final OtpService otpService;
    private final EmailService emailService;
    private final PasswordEncoder passwordEncoder;

    public RegisterServiceImpl(
        AccountRepository accountRepository,
        PendingRegistrationRepository pendingRegistrationRepository,
        MajorRepository majorRepository,
        EducationSystemRepository educationSystemRepository,
        CohortRepository cohortRepository,
        StudentProfileRepository studentProfileRepository,
        OtpService otpService,
        EmailService emailService,
        PasswordEncoder passwordEncoder) {
            this.accountRepository = accountRepository;
            this.pendingRegistrationRepository = pendingRegistrationRepository;
            this.majorRepository = majorRepository;
            this.educationSystemRepository = educationSystemRepository;
            this.cohortRepository = cohortRepository;
            this.studentProfileRepository = studentProfileRepository;
            this.otpService = otpService;
            this.emailService = emailService;
            this.passwordEncoder = passwordEncoder;
    }

    @Override
    public RegistrationOtpResponse startRegistration(RegisterRequest request) {
        String email = EmailNormalizer.normalize(request.email());

        PasswordPolicy.validate(request.password());

        if (accountRepository.existsByEmail(email)) {
            throw new IllegalStateException("Email already exists.");
        }

        validateCatalogReferences(
                request.majorId(),
                request.educationSystemId(),
                request.cohortId()
        );

        String passwordHash = passwordEncoder.encode(request.password());

        PendingRegistration pendingRegistration = new PendingRegistration(
                request.fullName(),
                email,
                passwordHash,
                request.majorId(),
                request.educationSystemId(),
                request.cohortId(),
                request.academicContext()
        );

        String otp = otpService.issueOtp(email, OtpPurpose.REGISTER);
        pendingRegistrationRepository.save(email, pendingRegistration, PENDING_REGISTRATION_TTL);
        emailService.sendOtp(email, otp);
        Duration resendCooldown = otpService.getResendCooldownRemaining(email, OtpPurpose.REGISTER);

        return new RegistrationOtpResponse("A registration OTP has been sent.",resendCooldown.toSeconds());
    }

    @Override
    public RegistrationOtpResponse resendRegistrationOtp(String email) {
        String normalizedEmail = EmailNormalizer.normalize(email);

        if (pendingRegistrationRepository.findByEmail(normalizedEmail).isEmpty()) {
                throw new IllegalStateException("Pending registration not found or expired.");
        }

        String otp = otpService.issueOtp(normalizedEmail, OtpPurpose.REGISTER);
        emailService.sendOtp(normalizedEmail, otp);

        Duration resendCooldown = otpService.getResendCooldownRemaining(normalizedEmail, OtpPurpose.REGISTER);

        return new RegistrationOtpResponse("A new registration OTP has been sent.", resendCooldown.toSeconds());
    } 

    @Override
    @Transactional
    public void verifyRegistrationOtp(String email, String otp) {
        String normalizedEmail = EmailNormalizer.normalize(email);

        PendingRegistration pendingRegistration =
                pendingRegistrationRepository
                        .findByEmail(normalizedEmail)
                        .orElseThrow(() ->
                                new IllegalStateException(
                                        "Pending registration not found or expired."
                                )
                        );
        OtpVerificationResult otpResult = otpService.verifyOtp(normalizedEmail, OtpPurpose.REGISTER, otp);

        if (otpResult.status() == OtpVerificationStatus.LOCKED) {
                throw new OtpVerificationLockedException(
                        "OTP verification is temporarily locked.",
                        otpResult.lockRemainingSeconds()
                );
        }

        if (otpResult.status() == OtpVerificationStatus.INVALID) {
                throw new IllegalArgumentException(
                        "OTP is invalid or expired."
                );
        }

        if (accountRepository.existsByEmail(normalizedEmail)) {
            pendingRegistrationRepository.deleteByEmail(normalizedEmail);

            throw new IllegalStateException(
                    "Email already exists."
            );
        }

        Major major = pendingRegistration.majorId() == null
                ? null
                : majorRepository
                        .findByIdAndStatus(pendingRegistration.majorId(), CatalogStatus.ACTIVE)
                        .orElseThrow(() ->
                                new IllegalArgumentException(
                                        "Major not found."
                                )
                        );

        EducationSystem educationSystem =
                pendingRegistration.educationSystemId() == null
                        ? null
                        : educationSystemRepository
                                .findByIdAndStatus(
                                        pendingRegistration.educationSystemId(), CatalogStatus.ACTIVE
                                )
                                .orElseThrow(() ->
                                        new IllegalArgumentException(
                                                "Education system not found."
                                        )
                                );

        Cohort cohort = pendingRegistration.cohortId() == null
                ? null
                : cohortRepository
                        .findByIdAndStatus(pendingRegistration.cohortId(), CatalogStatus.ACTIVE)
                        .orElseThrow(() ->
                                new IllegalArgumentException(
                                        "Cohort not found."
                                )
                        );

        Account studentAccount = accountRepository.save(
                new Account(
                        pendingRegistration.fullName(),
                        pendingRegistration.email(),
                        pendingRegistration.passwordHash(),
                        AccountRole.STUDENT,
                        AccountAccessStatus.ACTIVE,
                        false
                )
        );

        studentProfileRepository.save(
                new StudentProfile(
                        studentAccount,
                        major,
                        educationSystem,
                        cohort,
                        pendingRegistration.academicContext()
                )
        );

        pendingRegistrationRepository.deleteByEmail(normalizedEmail);
    }

    private void validateCatalogReferences(
            UUID majorId,
            UUID educationSystemId,
            UUID cohortId
    ) {
        if (majorId != null && !majorRepository.existsByIdAndStatus(majorId, CatalogStatus.ACTIVE)) {
            throw new IllegalArgumentException("Major not found.");
        }
        if (educationSystemId != null && !educationSystemRepository.existsByIdAndStatus(educationSystemId, CatalogStatus.ACTIVE)) {
            throw new IllegalArgumentException("Education system not found.");
        }
        if (cohortId != null && !cohortRepository.existsByIdAndStatus(cohortId, CatalogStatus.ACTIVE)) {
            throw new IllegalArgumentException("Cohort not found.");
        }
    }
}

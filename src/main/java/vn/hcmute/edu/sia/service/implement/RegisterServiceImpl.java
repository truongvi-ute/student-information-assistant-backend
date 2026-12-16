package vn.hcmute.edu.sia.service.implement;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import vn.hcmute.edu.sia.util.EmailNormalizer;
import vn.hcmute.edu.sia.validation.PasswordPolicy;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

import vn.hcmute.edu.sia.dto.internal.IssuedOtp;
import vn.hcmute.edu.sia.dto.internal.OtpVerificationResult;
import vn.hcmute.edu.sia.dto.internal.PendingRegistration;
import vn.hcmute.edu.sia.dto.request.RegisterRequest;
import vn.hcmute.edu.sia.dto.response.RegistrationOtpResponse;
import vn.hcmute.edu.sia.enums.OtpDeliveryStatus;
import vn.hcmute.edu.sia.exception.RegistrationUnavailableException;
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
import vn.hcmute.edu.sia.service.OtpService;
import vn.hcmute.edu.sia.service.RegisterService;
import vn.hcmute.edu.sia.entity.EducationSystem;
import vn.hcmute.edu.sia.entity.Major;
import vn.hcmute.edu.sia.entity.Cohort;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.StudentProfile;
@Service
public class RegisterServiceImpl implements RegisterService {

    private final AccountRepository accountRepository;
    private final PendingRegistrationRepository pendingRegistrationRepository;
    private final MajorRepository majorRepository;
    private final EducationSystemRepository educationSystemRepository;
    private final CohortRepository cohortRepository;
    private final StudentProfileRepository studentProfileRepository;
    private final OtpService otpService;
    private final PasswordEncoder passwordEncoder;

    public RegisterServiceImpl(
        AccountRepository accountRepository,
        PendingRegistrationRepository pendingRegistrationRepository,
        MajorRepository majorRepository,
        EducationSystemRepository educationSystemRepository,
        CohortRepository cohortRepository,
        StudentProfileRepository studentProfileRepository,
        OtpService otpService,
        PasswordEncoder passwordEncoder) {
            this.accountRepository = accountRepository;
            this.pendingRegistrationRepository = pendingRegistrationRepository;
            this.majorRepository = majorRepository;
            this.educationSystemRepository = educationSystemRepository;
            this.cohortRepository = cohortRepository;
            this.studentProfileRepository = studentProfileRepository;
            this.otpService = otpService;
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

        if (request.registrationId() != null) {
            PendingRegistration current = requireRegistration(email, request.registrationId());
            if (sameDetails(request, current)) {
                return registrationResponse(current, null);
            }
        }

        String passwordHash = passwordEncoder.encode(request.password());

        PendingRegistration pendingRegistration = new PendingRegistration(
                UUID.randomUUID(),
                request.fullName(),
                email,
                passwordHash,
                request.majorId(),
                request.educationSystemId(),
                request.cohortId(),
                request.academicContext()
        );

        return sendRegistrationOtp(pendingRegistration, request.registrationId());
    }

    private boolean sameDetails(RegisterRequest request, PendingRegistration current) {
        return request.fullName().equals(current.fullName())
                && Objects.equals(request.majorId(), current.majorId())
                && Objects.equals(request.educationSystemId(), current.educationSystemId())
                && Objects.equals(request.cohortId(), current.cohortId())
                && Objects.equals(request.academicContext(), current.academicContext())
                && passwordEncoder.matches(request.password(), current.passwordHash());
    }

    private PendingRegistration requireRegistration(String email, UUID registrationId) {
        return pendingRegistrationRepository.findByEmail(email)
                .filter(current -> registrationId != null && registrationId.equals(current.registrationId()))
                .orElseThrow(RegistrationUnavailableException::new);
    }

    @Override
    public RegistrationOtpResponse resendRegistrationOtp(String email, UUID registrationId) {
        String normalizedEmail = EmailNormalizer.normalize(email);
        PendingRegistration current = requireRegistration(normalizedEmail, registrationId);
        if (accountRepository.existsByEmail(normalizedEmail)) {
            throw new IllegalStateException("Email already exists.");
        }
        return sendRegistrationOtp(current, registrationId);
    }

    private RegistrationOtpResponse sendRegistrationOtp(PendingRegistration registration, UUID expectedId) {
        IssuedOtp otp = otpService.issueRegistrationOtp(registration, expectedId);
        return registrationResponse(registration, otpService.sendOtp(otp));
    }

    private RegistrationOtpResponse registrationResponse(PendingRegistration registration, OtpDeliveryStatus deliveryStatus) {
        var remaining = pendingRegistrationRepository.getRemainingTime(registration.email(), registration.registrationId());
        String message = switch (deliveryStatus) {
            case null -> "Continue your pending registration.";
            case ACCEPTED -> "A registration OTP has been sent.";
            case REJECTED -> "Unable to send the registration OTP. Please try again later.";
            case UNKNOWN -> "OTP delivery could not be confirmed. Please check your email.";
        };
        return new RegistrationOtpResponse(message, remaining.resendSeconds(), deliveryStatus,
                registration.registrationId(), remaining.registrationSeconds(), remaining.otpSeconds(),
                remaining.lockSeconds(), deliveryStatus == null);
    }

    @Override
    @Transactional
    public void verifyRegistrationOtp(String email, UUID registrationId, String otp) {
        String normalizedEmail = EmailNormalizer.normalize(email);
        PendingRegistration pendingRegistration = requireRegistration(normalizedEmail, registrationId);
        OtpVerificationResult otpResult = otpService.verifyRegistrationOtp(normalizedEmail, registrationId, otp);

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

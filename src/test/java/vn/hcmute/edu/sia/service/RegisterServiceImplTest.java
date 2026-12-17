package vn.hcmute.edu.sia.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import vn.hcmute.edu.sia.dto.internal.OtpVerificationResult;
import vn.hcmute.edu.sia.dto.internal.PendingRegistration;
import vn.hcmute.edu.sia.dto.request.RegisterRequest;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.StudentProfile;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.CatalogStatus;
import vn.hcmute.edu.sia.enums.OtpVerificationStatus;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.CohortRepository;
import vn.hcmute.edu.sia.repository.EducationSystemRepository;
import vn.hcmute.edu.sia.repository.MajorRepository;
import vn.hcmute.edu.sia.repository.PendingRegistrationRepository;
import vn.hcmute.edu.sia.repository.StudentProfileRepository;
import vn.hcmute.edu.sia.service.implement.RegisterServiceImpl;

class RegisterServiceImplTest {

    private AccountRepository accountRepository;
    private PendingRegistrationRepository pendingRegistrationRepository;
    private MajorRepository majorRepository;
    private EducationSystemRepository educationSystemRepository;
    private CohortRepository cohortRepository;
    private StudentProfileRepository studentProfileRepository;
    private OtpService otpService;
    private RegisterServiceImpl registerService;

    @BeforeEach
    void setUp() {
        accountRepository = mock(AccountRepository.class);
        pendingRegistrationRepository = mock(PendingRegistrationRepository.class);
        majorRepository = mock(MajorRepository.class);
        educationSystemRepository = mock(EducationSystemRepository.class);
        cohortRepository = mock(CohortRepository.class);
        studentProfileRepository = mock(StudentProfileRepository.class);
        otpService = mock(OtpService.class);

        registerService = new RegisterServiceImpl(
                accountRepository,
                pendingRegistrationRepository,
                majorRepository,
                educationSystemRepository,
                cohortRepository,
                studentProfileRepository,
                otpService,
                new BCryptPasswordEncoder()
        );
    }

    @Test
    void startRegistration_PasswordWithoutDigits_ThrowsIllegalArgumentException() {
        RegisterRequest request = new RegisterRequest(
                "Nguyen Van A",
                "student@hcmute.edu.vn",
                "OnlyLetters",
                null,
                null,
                null,
                null,
                null
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> registerService.startRegistration(request)
        );
        verifyNoInteractions(otpService);
    }

    @Test
    void startRegistration_NonExistentMajorId_ThrowsIllegalArgumentExceptionBeforeSendingOtp() {
        UUID invalidMajorId = UUID.randomUUID();
        when(accountRepository.existsByEmail("student@hcmute.edu.vn")).thenReturn(false);
        when(majorRepository.existsByIdAndStatus(invalidMajorId, CatalogStatus.ACTIVE)).thenReturn(false);

        RegisterRequest request = new RegisterRequest(
                "Nguyen Van A",
                "student@hcmute.edu.vn",
                "Pass1234",
                invalidMajorId,
                null,
                null,
                null,
                null
        );

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> registerService.startRegistration(request)
        );
        assertEquals("Major not found.", ex.getMessage());
        verifyNoInteractions(otpService);
    }

    @Test
    void verifyRegistrationOtp_CohortDeactivatedAfterOtp_DoesNotCreateStudent() {
        String email = "student@hcmute.edu.vn";
        UUID cohortId = UUID.randomUUID();
        PendingRegistration pending = new PendingRegistration(
                UUID.randomUUID(),
                "Nguyen Van A", email, "encoded-hash", null, null, cohortId, null
        );
        when(pendingRegistrationRepository.findByEmail(email)).thenReturn(Optional.of(pending));
        when(otpService.verifyRegistrationOtp(email, pending.registrationId(), "123456"))
                .thenReturn(new OtpVerificationResult(OtpVerificationStatus.VERIFIED, 0));
        when(cohortRepository.findByIdAndStatus(cohortId, CatalogStatus.ACTIVE)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> registerService.verifyRegistrationOtp(email, pending.registrationId(), "123456"));

        verify(cohortRepository).findByIdAndStatus(cohortId, CatalogStatus.ACTIVE);
        verify(accountRepository, never()).save(any());
        verifyNoInteractions(studentProfileRepository);
    }

    @Test
    void verifyRegistrationOtp_ValidOtp_CreatesStudentAccount() {
        PendingRegistration pending = new PendingRegistration(
                UUID.randomUUID(),
                "Nguyen Van A",
                "student@hcmute.edu.vn",
                "encoded-hash",
                null,
                null,
                null,
                "CNTT"
        );
        when(pendingRegistrationRepository.findByEmail("student@hcmute.edu.vn"))
                .thenReturn(Optional.of(pending));
        when(otpService.verifyRegistrationOtp("student@hcmute.edu.vn", pending.registrationId(), "123456"))
                .thenReturn(new OtpVerificationResult(OtpVerificationStatus.VERIFIED, 0));
        when(accountRepository.existsByEmail("student@hcmute.edu.vn")).thenReturn(false);
        when(accountRepository.save(any(Account.class))).thenAnswer(inv -> inv.getArgument(0));

        registerService.verifyRegistrationOtp("  STUDENT@hcmute.edu.vn ", pending.registrationId(), "123456");

        ArgumentCaptor<Account> accountCaptor = ArgumentCaptor.forClass(Account.class);
        verify(accountRepository).save(accountCaptor.capture());
        Account savedAccount = accountCaptor.getValue();
        assertEquals("student@hcmute.edu.vn", savedAccount.getEmail());
        assertEquals(AccountRole.STUDENT, savedAccount.getRole());
        assertEquals(AccountAccessStatus.ACTIVE, savedAccount.getAccessStatus());
        assertFalse(savedAccount.isPasswordChangeRequired());

        verify(studentProfileRepository).save(any(StudentProfile.class));
        verify(otpService).verifyRegistrationOtp("student@hcmute.edu.vn", pending.registrationId(), "123456");
    }
}

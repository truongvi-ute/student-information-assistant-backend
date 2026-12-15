package vn.hcmute.edu.sia.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import vn.hcmute.edu.sia.dto.request.ChangePasswordRequest;
import vn.hcmute.edu.sia.dto.response.PasswordChangedResponse;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.security.ChatSessionRegistry;
import vn.hcmute.edu.sia.service.implement.ChangePasswordServiceImpl;

class ChangePasswordServiceImplTest {

    private AccountRepository accountRepository;
    private PasswordEncoder passwordEncoder;
    private ChatSessionRegistry chatSessions;
    private ChangePasswordServiceImpl changePasswordService;

    @BeforeEach
    void setUp() {
        accountRepository = mock(AccountRepository.class);
        passwordEncoder = new BCryptPasswordEncoder();
        chatSessions = mock(ChatSessionRegistry.class);
        changePasswordService = new ChangePasswordServiceImpl(
                accountRepository,
                passwordEncoder,
                chatSessions
        );
    }

    @Test
    void changePassword_ValidRequest_ClearsPasswordChangeFlagAndRevokesAllTokens() {
        UUID accountId = UUID.randomUUID();
        Account advisor = new Account(
                "Advisor",
                "advisor@hcmute.edu.vn",
                passwordEncoder.encode("InitPass1"),
                AccountRole.ADVISOR,
                AccountAccessStatus.ACTIVE,
                true
        );
        ReflectionTestUtils.setField(advisor, "id", accountId);
        when(accountRepository.findById(accountId)).thenReturn(Optional.of(advisor));

        PasswordChangedResponse response = changePasswordService.changePassword(
                accountId,
                new ChangePasswordRequest("InitPass1", "NewPass2", "NewPass2")
        );

        assertEquals("Password changed successfully.", response.message());
        assertFalse(advisor.isPasswordChangeRequired());
        assertTrue(passwordEncoder.matches("NewPass2", advisor.getPasswordHash()));
        verify(accountRepository).save(advisor);
        verify(chatSessions).closeAfterCommit(accountId, advisor.getPasswordHash());
    }

    @Test
    void changePassword_WrongCurrentPassword_ThrowsIllegalArgumentException() {
        UUID accountId = UUID.randomUUID();
        Account account = new Account(
                "Student",
                "student@hcmute.edu.vn",
                passwordEncoder.encode("Current1"),
                AccountRole.STUDENT,
                AccountAccessStatus.ACTIVE,
                false
        );
        ReflectionTestUtils.setField(account, "id", accountId);
        when(accountRepository.findById(accountId)).thenReturn(Optional.of(account));

        assertThrows(
                IllegalArgumentException.class,
                () -> changePasswordService.changePassword(
                        accountId,
                        new ChangePasswordRequest("WrongPass1", "NewPass2", "NewPass2")
                )
        );
        verifyNoInteractions(chatSessions);
    }

    @Test
    void changePassword_MismatchedConfirmationOrSamePassword_ThrowsIllegalArgumentException() {
        UUID accountId = UUID.randomUUID();
        Account account = new Account(
                "Student",
                "student@hcmute.edu.vn",
                passwordEncoder.encode("Current1"),
                AccountRole.STUDENT,
                AccountAccessStatus.ACTIVE,
                false
        );
        ReflectionTestUtils.setField(account, "id", accountId);
        when(accountRepository.findById(accountId)).thenReturn(Optional.of(account));

        assertThrows(
                IllegalArgumentException.class,
                () -> changePasswordService.changePassword(
                        accountId,
                        new ChangePasswordRequest("Current1", "NewPass2", "OtherPass2")
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> changePasswordService.changePassword(
                        accountId,
                        new ChangePasswordRequest("Current1", "Current1", "Current1")
                )
        );
        verifyNoInteractions(chatSessions);
    }
}

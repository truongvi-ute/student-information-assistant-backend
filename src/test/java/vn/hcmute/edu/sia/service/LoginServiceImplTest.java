package vn.hcmute.edu.sia.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import vn.hcmute.edu.sia.dto.internal.IssuedTokens;
import vn.hcmute.edu.sia.dto.internal.LoginResult;
import vn.hcmute.edu.sia.dto.request.LoginRequest;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.exception.LoginLockedException;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.LoginAttemptRepository;
import vn.hcmute.edu.sia.service.implement.LoginServiceImpl;

class LoginServiceImplTest {

    private AccountRepository accountRepository;
    private LoginAttemptRepository loginAttemptRepository;
    private PasswordEncoder passwordEncoder;
    private RefreshTokenService refreshTokenService;
    private LoginServiceImpl loginService;

    @BeforeEach
    void setUp() {
        accountRepository = mock(AccountRepository.class);
        loginAttemptRepository = mock(LoginAttemptRepository.class);
        passwordEncoder = new BCryptPasswordEncoder();
        refreshTokenService = mock(RefreshTokenService.class);
        loginService = new LoginServiceImpl(
                accountRepository,
                loginAttemptRepository,
                passwordEncoder,
                refreshTokenService
        );
    }

    @Test
    void login_ValidCredentials_ReturnsTokensAndClearsFailedAttempts() {
        Account account = new Account(
                "Test Student",
                "student@hcmute.edu.vn",
                passwordEncoder.encode("Pass1234"),
                AccountRole.STUDENT,
                AccountAccessStatus.ACTIVE,
                false
        );
        when(loginAttemptRepository.isLoginLocked("student@hcmute.edu.vn")).thenReturn(false);
        when(accountRepository.findByEmail("student@hcmute.edu.vn")).thenReturn(Optional.of(account));
        when(refreshTokenService.issue(account)).thenReturn(
                new IssuedTokens("jwt-access", "opaque-refresh", Duration.ofDays(7))
        );

        LoginResult result = loginService.login(new LoginRequest("  STUDENT@hcmute.edu.vn ", "Pass1234"));

        assertEquals("jwt-access", result.response().accessToken());
        assertEquals(AccountRole.STUDENT, result.response().role());
        assertFalse(result.response().mustChangePassword());
        verify(loginAttemptRepository).clearFailedAttempts("student@hcmute.edu.vn");
    }

    @Test
    void login_WrongPassword_ThrowsUnauthorized() {
        Account account = new Account(
                "Test Student",
                "student@hcmute.edu.vn",
                passwordEncoder.encode("Pass1234"),
                AccountRole.STUDENT,
                AccountAccessStatus.ACTIVE,
                false
        );
        when(loginAttemptRepository.isLoginLocked("student@hcmute.edu.vn")).thenReturn(false);
        when(accountRepository.findByEmail("student@hcmute.edu.vn")).thenReturn(Optional.of(account));
        when(loginAttemptRepository.incrementFailedAttempts(eq("student@hcmute.edu.vn"), any()))
                .thenReturn(1L);

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> loginService.login(new LoginRequest("student@hcmute.edu.vn", "WrongPass1"))
        );

        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
        verifyNoInteractions(refreshTokenService);
    }

    @Test
    void login_BlockedAccount_ThrowsForbidden() {
        Account account = new Account(
                "Blocked Student",
                "student@hcmute.edu.vn",
                passwordEncoder.encode("Pass1234"),
                AccountRole.STUDENT,
                AccountAccessStatus.BLOCKED,
                false
        );
        when(loginAttemptRepository.isLoginLocked("student@hcmute.edu.vn")).thenReturn(false);
        when(accountRepository.findByEmail("student@hcmute.edu.vn")).thenReturn(Optional.of(account));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> loginService.login(new LoginRequest("student@hcmute.edu.vn", "Pass1234"))
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(refreshTokenService);
    }

    @Test
    void login_FifthFailedAttempt_LocksAccountAndThrowsLoginLockedException() {
        Account account = new Account(
                "Test Student",
                "student@hcmute.edu.vn",
                passwordEncoder.encode("Pass1234"),
                AccountRole.STUDENT,
                AccountAccessStatus.ACTIVE,
                false
        );
        when(loginAttemptRepository.isLoginLocked("student@hcmute.edu.vn")).thenReturn(false);
        when(accountRepository.findByEmail("student@hcmute.edu.vn")).thenReturn(Optional.of(account));
        when(loginAttemptRepository.incrementFailedAttempts(eq("student@hcmute.edu.vn"), any()))
                .thenReturn(5L);
        when(loginAttemptRepository.getLoginLockRemaining("student@hcmute.edu.vn"))
                .thenReturn(Duration.ofSeconds(300));

        LoginLockedException ex = assertThrows(
                LoginLockedException.class,
                () -> loginService.login(new LoginRequest("student@hcmute.edu.vn", "WrongPass1"))
        );

        assertEquals(300L, ex.getLockRemainingSeconds());
        verify(loginAttemptRepository).lockLogin(eq("student@hcmute.edu.vn"), any());
        verify(loginAttemptRepository).clearFailedAttempts("student@hcmute.edu.vn");
    }
}

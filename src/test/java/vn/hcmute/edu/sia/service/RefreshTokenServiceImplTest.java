package vn.hcmute.edu.sia.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import io.jsonwebtoken.JwtException;
import vn.hcmute.edu.sia.dto.internal.IssuedTokens;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.RefreshTokenRepository;
import vn.hcmute.edu.sia.repository.RefreshTokenRepository.RefreshTokenRecord;
import vn.hcmute.edu.sia.repository.RefreshTokenRepository.RotationResult;
import vn.hcmute.edu.sia.security.ChatSessionRegistry;
import vn.hcmute.edu.sia.security.JwtService;
import vn.hcmute.edu.sia.service.implement.RefreshTokenServiceImpl;

class RefreshTokenServiceImplTest {

    private AccountRepository accountRepository;
    private RefreshTokenRepository refreshTokenRepository;
    private JwtService jwtService;
    private RefreshTokenServiceImpl refreshTokenService;

    @BeforeEach
    void setUp() {
        accountRepository = mock(AccountRepository.class);
        refreshTokenRepository = mock(RefreshTokenRepository.class);
        jwtService = new JwtService("sia-backend-local-development-secret-key-2026", 900_000L, refreshTokenRepository);
        refreshTokenService = new RefreshTokenServiceImpl(
                accountRepository,
                refreshTokenRepository,
                jwtService,
                mock(ChatSessionRegistry.class),
                604_800_000L,
                2_592_000_000L
        );
    }

    @Test
    void refresh_ValidActiveStudentToken_RotatesAndReturnsNewTokens() {
        UUID accountId = UUID.randomUUID();
        Account student = new Account(
                "Student",
                "student@hcmute.edu.vn",
                "hash",
                AccountRole.STUDENT,
                AccountAccessStatus.ACTIVE,
                false
        );
        ReflectionTestUtils.setField(student, "id", accountId);

        when(refreshTokenRepository.create(anyString(), eq(accountId), anyString(), eq("hash"), anyLong(), any(), any()))
                .thenReturn(true);
        IssuedTokens issued = refreshTokenService.issue(student);

        RefreshTokenRecord record = new RefreshTokenRecord(
                accountId,
                "family-1",
                System.currentTimeMillis() + Duration.ofDays(20).toMillis(),
                false
        );
        when(refreshTokenRepository.find(anyString())).thenReturn(Optional.of(record));
        when(accountRepository.findById(accountId)).thenReturn(Optional.of(student));
        when(refreshTokenRepository.rotate(anyString(), anyString(), eq(record), eq("hash"), any(), anyLong()))
                .thenReturn(RotationResult.ROTATED);

        IssuedTokens refreshed = refreshTokenService.refresh(issued.refreshToken());

        when(refreshTokenRepository.isFamilyActive("family-1", "hash")).thenReturn(true);
        var session = jwtService.parseAccessToken(refreshed.accessToken());
        assertEquals(accountId, session.accountId());
        jwtService.validateSession(session, student);
        when(refreshTokenRepository.isFamilyActive("family-1", "hash")).thenReturn(false);
        assertThrows(JwtException.class, () -> jwtService.validateSession(session, student));
        assertNotNull(refreshed.refreshToken());
        assertNotEquals(issued.refreshToken(), refreshed.refreshToken());
    }

    @Test
    void refresh_ReusedToken_ThrowsUnauthorized() {
        UUID accountId = UUID.randomUUID();
        Account student = new Account(
                "Student",
                "student@hcmute.edu.vn",
                "hash",
                AccountRole.STUDENT,
                AccountAccessStatus.ACTIVE,
                false
        );
        ReflectionTestUtils.setField(student, "id", accountId);

        when(refreshTokenRepository.create(anyString(), eq(accountId), anyString(), eq("hash"), anyLong(), any(), any()))
                .thenReturn(true);
        IssuedTokens issued = refreshTokenService.issue(student);

        RefreshTokenRecord record = new RefreshTokenRecord(
                accountId,
                "family-reused",
                System.currentTimeMillis() + Duration.ofDays(20).toMillis(),
                true
        );
        when(refreshTokenRepository.find(anyString())).thenReturn(Optional.of(record));
        when(accountRepository.findById(accountId)).thenReturn(Optional.of(student));
        when(refreshTokenRepository.rotate(anyString(), anyString(), eq(record), eq("hash"), any(), anyLong()))
                .thenReturn(RotationResult.REUSED);

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> refreshTokenService.refresh(issued.refreshToken())
        );

        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatusCode());
    }

    @Test
    void refresh_AdvisorWithPasswordChangeRequired_RevokesFamilyAndThrowsForbidden() {
        UUID accountId = UUID.randomUUID();
        Account advisor = new Account(
                "Advisor",
                "advisor@hcmute.edu.vn",
                "hash",
                AccountRole.ADVISOR,
                AccountAccessStatus.ACTIVE,
                true
        );
        ReflectionTestUtils.setField(advisor, "id", accountId);

        when(refreshTokenRepository.create(anyString(), eq(accountId), anyString(), eq("hash"), anyLong(), any(), any()))
                .thenReturn(true);
        IssuedTokens issued = refreshTokenService.issue(advisor);

        RefreshTokenRecord record = new RefreshTokenRecord(
                accountId,
                "family-advisor",
                System.currentTimeMillis() + Duration.ofDays(20).toMillis(),
                false
        );
        when(refreshTokenRepository.find(anyString())).thenReturn(Optional.of(record));
        when(accountRepository.findById(accountId)).thenReturn(Optional.of(advisor));

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> refreshTokenService.refresh(issued.refreshToken())
        );

        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verify(refreshTokenRepository).revokeFamily("family-advisor");
    }
}

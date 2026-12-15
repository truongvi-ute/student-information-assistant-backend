package vn.hcmute.edu.sia.security;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import javax.crypto.SecretKey;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.repository.RefreshTokenRepository;

@Service
public class JwtService {

    private final SecretKey signingKey;
    private final long accessTokenExpiration;
    private final RefreshTokenRepository refreshTokenRepository;

    public JwtService(
        @Value("${jwt.secret}") String secret,
        @Value("${jwt.access-token-expiration}") long accessTokenExpiration,
        RefreshTokenRepository refreshTokenRepository) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.signingKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.accessTokenExpiration = accessTokenExpiration;
    }

    public String generateAccessToken(Account account, String familyId) {
        Instant now = Instant.now();
        Instant expiration = now.plusMillis(accessTokenExpiration);

        return Jwts.builder()
            .subject(account.getId().toString())
            .claim("sid", familyId)
            .claim("role", account.getRole().name())
            .issuedAt(Date.from(now))
            .expiration(Date.from(expiration))
            .signWith(signingKey)
            .compact();
    }

    public record AccessSession(UUID accountId, String familyId) {}

    public AccessSession parseAccessToken(String token) {
        Claims claims = Jwts.parser()
            .verifyWith(signingKey)
            .build()
            .parseSignedClaims(token)
            .getPayload();

        String familyId = claims.get("sid", String.class);
        if (familyId == null) {
            throw new JwtException("Missing session identifier.");
        }
        return new AccessSession(UUID.fromString(claims.getSubject()), familyId);
    }

    public void validateSession(AccessSession session, Account account) {
        if (!session.accountId().equals(account.getId())
                || !refreshTokenRepository.isFamilyActive(session.familyId(), account.getPasswordHash())) {
            throw new JwtException("Session is no longer active.");
        }
    }
}
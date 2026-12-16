package vn.hcmute.edu.sia.entity;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.util.EmailNormalizer;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.UpdateTimestamp;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.util.EmailNormalizer;

@Entity
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "users")
public class Account {
    @Id 
    @GeneratedValue ()
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "full_name", nullable = false, length = 150)
    private String fullName;

    @Column(name = "email", nullable = false, unique = true, length = 255)
    private String email;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 20, updatable = false)
    private AccountRole role;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AccountAccessStatus accessStatus;

    @Column(name = "must_change_password", nullable = false)
    private boolean passwordChangeRequired;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Account(
            String fullName,
            String email,
            String passwordHash,
            AccountRole role,
            AccountAccessStatus accessStatus,
            boolean passwordChangeRequired
    ) {
        this.fullName = normalizeFullName(fullName);
        this.email = EmailNormalizer.normalize(email);
        this.passwordHash = passwordHash;
        this.role = role;
        this.accessStatus = accessStatus;
        this.passwordChangeRequired = passwordChangeRequired;
    }

    private String normalizeFullName(String fullName) {
        String name = fullName == null ? "" : fullName.replaceAll("[\\p{Zs}\\u200B\\uFEFF]", " ").strip();
        if (name.isEmpty()) {
            throw new IllegalArgumentException("Full name must not be blank");
        }
        if (name.length() > 150) {
            throw new IllegalArgumentException("Full name must not exceed 150 characters");
        }
        return name;
    }

    public void updateFullName(String fullName) {
        this.fullName = normalizeFullName(fullName);
    }

    public void changePassword(String newPasswordHash) {
        resetPassword(newPasswordHash);
    }

    public void resetPassword(String newPasswordHash) {
        if (newPasswordHash == null || newPasswordHash.isBlank()) {
            throw new IllegalArgumentException("Password hash must not be blank");
        }
        this.passwordHash = newPasswordHash;
        this.passwordChangeRequired = false;
    }

    public void requirePasswordChange() {
        this.passwordChangeRequired = true;
    }

    public AccountRole getRole() {
        return role;
    }
    
    public boolean isPasswordChangeRequired() {
        return passwordChangeRequired;
    }

    public void block() {
        this.accessStatus = AccountAccessStatus.BLOCKED;
    }

    public void activate() {
        this.accessStatus = AccountAccessStatus.ACTIVE;
    }

    public boolean isActive() {
        return this.accessStatus == AccountAccessStatus.ACTIVE;
    }
}

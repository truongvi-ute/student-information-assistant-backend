package vn.hcmute.edu.sia.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import vn.hcmute.edu.sia.dto.response.AdminUserResponse;
import vn.hcmute.edu.sia.dto.response.AdminUserSummary;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;

public interface AccountRepository extends JpaRepository<Account, UUID> {
    boolean existsByEmail(String email);
    Optional<Account> findByEmail(String email);
    List<Account> findAllByRole(AccountRole role);
    Optional<Account> findById(UUID accountId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Account a where a.id = :id")
    Optional<Account> findByIdForUpdate(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Account> findByIdAndAccessStatus(UUID id, AccountAccessStatus accessStatus);

    @Query("""
            select new vn.hcmute.edu.sia.dto.response.AdminUserSummary(
                a.id, a.fullName, a.email, a.role, a.accessStatus, a.passwordChangeRequired,
                a.createdAt, m.name, d.name)
            from Account a
            left join StudentProfile s on s.account = a
            left join s.major m
            left join AdvisorProfile p on p.account = a
            left join p.department d
            where a.role in (STUDENT, ADVISOR)
              and (:role is null or a.role = :role)
              and (:status is null or a.accessStatus = :status)
              and (locate(:keyword, lower(a.fullName)) > 0 or locate(:keyword, lower(a.email)) > 0)
            order by a.createdAt desc, a.id
            """)
    Page<AdminUserSummary> searchUsers(
            String keyword, AccountRole role, AccountAccessStatus status, Pageable pageable
    );

    @Query("""
            select new vn.hcmute.edu.sia.dto.response.AdminUserResponse(
                a.id, a.fullName, a.email, a.role, a.accessStatus, a.passwordChangeRequired,
                a.createdAt, m.name, e.name, c.name, d.name, p.phoneNumber, p.note)
            from Account a
            left join StudentProfile s on s.account = a
            left join s.major m
            left join s.educationSystem e
            left join s.cohort c
            left join AdvisorProfile p on p.account = a
            left join p.department d
            where a.id = :id
            """)
    Optional<AdminUserResponse> findUserDetails(UUID id);
}

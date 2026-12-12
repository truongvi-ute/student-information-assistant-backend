package vn.hcmute.edu.sia.service.implement;

import java.util.Locale;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import vn.hcmute.edu.sia.dto.request.CreateAdvisorRequest;
import vn.hcmute.edu.sia.dto.response.AdminUserResponse;
import vn.hcmute.edu.sia.dto.response.AdminUserSummary;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.AdvisorProfile;
import vn.hcmute.edu.sia.entity.Department;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.CatalogStatus;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.AdvisorProfileRepository;
import vn.hcmute.edu.sia.repository.AuditLogRepository;
import vn.hcmute.edu.sia.repository.DepartmentRepository;
import vn.hcmute.edu.sia.security.ChatSessionRegistry;
import vn.hcmute.edu.sia.service.AdminUserService;
import vn.hcmute.edu.sia.service.RefreshTokenService;
import vn.hcmute.edu.sia.validation.PasswordPolicy;

@Service
@RequiredArgsConstructor
public class AdminUserServiceImpl implements AdminUserService {

    private final AccountRepository accountRepository;
    private final AdvisorProfileRepository advisorProfileRepository;
    private final DepartmentRepository departmentRepository;
    private final AuditLogRepository auditLogRepository;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokenService;
    private final ChatSessionRegistry chatSessionRegistry;
    private final TransactionTemplate transaction;

    @Override
    @Transactional(readOnly = true)
    public Page<AdminUserSummary> searchUsers(
            String keyword, AccountRole role, AccountAccessStatus status, int page, int size
    ) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid page or size.");
        }
        if (role == AccountRole.ADMIN) {
            throw new IllegalArgumentException("Role must be STUDENT or ADVISOR.");
        }
        return accountRepository.searchUsers(
                keyword.trim().toLowerCase(Locale.ROOT), role, status, PageRequest.of(page, size)
        );
    }

    @Override
    @Transactional(readOnly = true)
    public AdminUserResponse getUser(UUID id) {
        AdminUserResponse user = accountRepository.findUserDetails(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found."));
        checkManagedRole(user.role());
        return user;
    }

    @Override
    @Transactional
    public AdminUserResponse createAdvisor(UUID actorId, CreateAdvisorRequest request) {
        PasswordPolicy.validate(request.initialPassword());
        if (accountRepository.existsByEmail(request.email())) {
            throw duplicateEmail();
        }
        Department department = departmentRepository.findByIdAndStatus(request.departmentId(), CatalogStatus.ACTIVE)
                .orElseThrow(() -> new IllegalArgumentException("Department not found or inactive."));

        Account advisor = new Account(
                request.fullName(), request.email(), passwordEncoder.encode(request.initialPassword()),
                AccountRole.ADVISOR, AccountAccessStatus.ACTIVE, true
        );
        AdvisorProfile profile = new AdvisorProfile(advisor, department, request.phoneNumber(), request.note());
        try {
            accountRepository.saveAndFlush(advisor);
        } catch (DataIntegrityViolationException exception) {
            if (exception.getCause() instanceof ConstraintViolationException violation
                    && "uq_users_email".equals(violation.getConstraintName())) {
                throw duplicateEmail();
            }
            throw exception;
        }
        advisorProfileRepository.save(profile);
        auditLogRepository.logAccountAction(actorId, "CREATE_ADVISOR", advisor.getId());
        return getUser(advisor.getId());
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public AdminUserResponse updateStatus(UUID actorId, UUID id, AccountAccessStatus status) {
        if (status == null) {
            throw new IllegalArgumentException("Account status is required.");
        }
        AdminUserResponse user = transaction.execute(tx -> changeStatus(actorId, id, status));
        if (status == AccountAccessStatus.ACTIVE) {
            return user;
        }

        return revokeBlockedSessions(id);
    }

    @Override
    public AdminUserResponse revokeBlockedSessions(UUID id) {
        // Giữ khóa dòng khi dọn phiên, tránh khóa lại tài khoản đã được mở.
        return transaction.execute(tx -> {
            boolean blocked = accountRepository.findByIdAndAccessStatus(id, AccountAccessStatus.BLOCKED).isPresent();
            AdminUserResponse user = getUser(id);
            if (blocked) {
                closeSessions(id);
            }
            return user;
        });
    }

    private AdminUserResponse changeStatus(UUID actorId, UUID id, AccountAccessStatus status) {
        Account account = accountRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found."));
        checkManagedRole(account.getRole());

        if (account.getAccessStatus() == status) {
            return getUser(id);
        }
        if (status == AccountAccessStatus.BLOCKED) {
            account.block();
            auditLogRepository.logAccountAction(actorId, "BLOCK_USER", id);
        } else {
            // Thu hồi lại trước khi mở khóa nếu lần khóa trước Redis chưa xử lý được.
            closeSessions(id);
            account.activate();
            auditLogRepository.logAccountAction(actorId, "UNBLOCK_USER", id);
        }
        return getUser(id);
    }

    private void checkManagedRole(AccountRole role) {
        if (role != AccountRole.STUDENT && role != AccountRole.ADVISOR) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cannot manage this account.");
        }
    }

    private ResponseStatusException duplicateEmail() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Email already exists.");
    }

    private void closeSessions(UUID id) {
        boolean closed = chatSessionRegistry.closeAll(id);
        try {
            refreshTokenService.revokeAll(id);
        } catch (DataAccessException exception) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Account remains blocked. Retry session revocation.", exception);
        }
        if (!closed) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Account remains blocked. Retry closing chat sessions.");
        }
    }
}

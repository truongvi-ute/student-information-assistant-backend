package vn.hcmute.edu.sia.service.implement;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.internal.AvatarFile;
import vn.hcmute.edu.sia.dto.request.UpdateProfileRequest;
import vn.hcmute.edu.sia.dto.response.AcademicOptionsResponse;
import vn.hcmute.edu.sia.dto.response.AcademicOptionsResponse.Option;
import vn.hcmute.edu.sia.dto.response.AccountProfileResponse;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.AdvisorProfile;
import vn.hcmute.edu.sia.entity.CatalogItem;
import vn.hcmute.edu.sia.entity.StudentProfile;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.CatalogStatus;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.AdvisorProfileRepository;
import vn.hcmute.edu.sia.repository.CatalogRepository;
import vn.hcmute.edu.sia.repository.CohortRepository;
import vn.hcmute.edu.sia.repository.EducationSystemRepository;
import vn.hcmute.edu.sia.repository.MajorRepository;
import vn.hcmute.edu.sia.repository.StudentProfileRepository;
import vn.hcmute.edu.sia.service.AccountService;
import vn.hcmute.edu.sia.service.AvatarStorageService;
import vn.hcmute.edu.sia.service.ChatService;
import vn.hcmute.edu.sia.validation.AvatarUploadValidator;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

@Slf4j
@Service
@RequiredArgsConstructor
public class AccountServiceImpl implements AccountService {
    private final AccountRepository accountRepository;
    private final AdvisorProfileRepository advisorProfileRepository;
    private final StudentProfileRepository studentProfileRepository;
    private final MajorRepository majorRepository;
    private final EducationSystemRepository educationSystemRepository;
    private final CohortRepository cohortRepository;
    private final ChatService chatService;
    private final AvatarStorageService avatarStorageService;
    private final AvatarUploadValidator avatarUploadValidator;
    private final ReentrantLock[] avatarLocks = Stream.generate(ReentrantLock::new)
            .limit(256).toArray(ReentrantLock[]::new);

    @Override
    @Transactional(readOnly = true)
    public AccountProfileResponse getMyProfile(UUID accountId) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Account not found"
                ));

        StudentProfile student = account.getRole() == AccountRole.STUDENT
                ? studentProfileRepository.findByAccount_Id(accountId).orElse(null) : null;
        AdvisorProfile advisor = account.getRole() == AccountRole.ADVISOR
                ? advisorProfileRepository.findByAccount_Id(accountId).orElse(null) : null;
        return profileResponse(account, student, advisor);
    }

    @Override
    @Transactional(readOnly = true)
    public AcademicOptionsResponse getAcademicOptions() {
        return new AcademicOptionsResponse(activeOptions(majorRepository),
                activeOptions(educationSystemRepository), activeOptions(cohortRepository));
    }

    private List<Option> activeOptions(CatalogRepository<?> repository) {
        return repository.search("", CatalogStatus.ACTIVE, Pageable.unpaged())
                .map(Option::from).getContent();
    }

    @Override
    @Transactional
    public AccountProfileResponse updateMyProfile(UUID accountId, UpdateProfileRequest request) {
        Account account = lockActiveAccount(accountId);
        validateProfileFields(account.getRole(), request);
        if (request.fullName() != null) {
            account.updateFullName(request.fullName());
        }

        StudentProfile student = null;
        AdvisorProfile advisor = null;
        if (account.getRole() == AccountRole.STUDENT) {
            student = studentProfileRepository.findByAccount_Id(accountId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Student profile not found"));
            student.updateAcademicProfile(
                    selection(request.majorId(), student.getMajor(), majorRepository, "Major"),
                    selection(request.educationSystemId(), student.getEducationSystem(),
                            educationSystemRepository, "Education system"),
                    selection(request.cohortId(), student.getCohort(), cohortRepository, "Cohort"),
                    request.academicContext() == null ? student.getAcademicContext() : request.academicContext());
        } else if (account.getRole() == AccountRole.ADVISOR) {
            advisor = advisorProfileRepository.findByAccount_Id(accountId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Advisor profile not found"));
            advisor.updateContactInfo(
                    request.phoneNumber() == null ? advisor.getPhoneNumber() : request.phoneNumber(),
                    request.note() == null ? advisor.getNote() : request.note());
        }

        if (request.file() != null || Boolean.TRUE.equals(request.removeAvatar())) {
            AvatarFile avatar = request.file() == null ? null : avatarUploadValidator.validate(request.file());
            accountRepository.flush();
            changeAvatar(accountId, avatar);
        }
        return profileResponse(account, student, advisor);
    }

    private void validateProfileFields(AccountRole role, UpdateProfileRequest request) {
        if (Boolean.TRUE.equals(request.removeAvatar()) && request.file() != null) {
            throw new IllegalArgumentException("Cannot replace and remove the avatar at the same time");
        }
        if (role != AccountRole.STUDENT && (request.majorId() != null || request.educationSystemId() != null
                || request.cohortId() != null || request.academicContext() != null)) {
            throw new IllegalArgumentException("Only students can update academic information");
        }
        if (role != AccountRole.ADVISOR && (request.phoneNumber() != null || request.note() != null)) {
            throw new IllegalArgumentException("Only advisors can update contact information");
        }
    }

    private AccountProfileResponse profileResponse(Account account, StudentProfile student, AdvisorProfile advisor) {
        return new AccountProfileResponse(account.getId(), account.getFullName(), account.getEmail(),
                account.getRole(), account.isPasswordChangeRequired(),
                student == null ? null : AccountProfileResponse.Student.from(student),
                advisor == null ? null : AccountProfileResponse.Advisor.from(advisor));
    }

    private <T extends CatalogItem> T selection(String value, T current, CatalogRepository<T> repository, String label) {
        // Không gửi trường thì giữ nguyên, gửi chuỗi rỗng để bỏ lựa chọn.
        if (value == null) {
            return current;
        }
        if (value.isBlank()) {
            return null;
        }
        UUID id;
        try {
            id = UUID.fromString(value);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(label + " ID is invalid");
        }
        if (current != null && current.getId().equals(id)) {
            return current;
        }
        return repository.findByIdAndStatus(id, CatalogStatus.ACTIVE)
                .orElseThrow(() -> new IllegalArgumentException(label + " does not exist or is inactive"));
    }

    private ReentrantLock avatarLock(UUID accountId) {
        return avatarLocks[Math.floorMod(accountId.hashCode(), avatarLocks.length)];
    }

    private void changeAvatar(UUID accountId, AvatarFile avatar) {
        try (AvatarChange change = new AvatarChange(avatarLock(accountId))) {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                AvatarFile previous = loadPreviousAvatar(accountId);
                if (previous == null && avatar == null) {
                    return;
                }
                change.holdUntilCompletion(() -> saveAvatar(accountId, previous), accountId);
            }
            saveAvatar(accountId, avatar);
        }
    }

    // Transfer ownership only after Spring accepts the synchronization.
    private static final class AvatarChange implements AutoCloseable {
        private final ReentrantLock lock;
        private boolean deferred;

        AvatarChange(ReentrantLock lock) {
            this.lock = lock;
            lock.lock();
        }

        void holdUntilCompletion(Runnable restore, UUID accountId) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    try {
                        if (status == STATUS_ROLLED_BACK) {
                            restore.run();
                        }
                    } catch (RuntimeException exception) {
                        log.error("Could not restore avatar for account {}", accountId, exception);
                    } finally {
                        lock.unlock();
                    }
                }
            });
            deferred = true;
        }

        @Override
        public void close() {
            if (!deferred) {
                lock.unlock();
            }
        }
    }

    private AvatarFile loadPreviousAvatar(UUID accountId) {
        try {
            return avatarStorageService.load(accountId);
        } catch (ResponseStatusException exception) {
            if (exception.getStatusCode() == HttpStatus.NOT_FOUND) {
                return null;
            }
            throw exception;
        }
    }

    private void saveAvatar(UUID accountId, AvatarFile avatar) {
        if (avatar == null) {
            avatarStorageService.delete(accountId);
        } else {
            avatarStorageService.store(accountId, avatar);
        }
    }

    private Account lockActiveAccount(UUID accountId) {
        return accountRepository.findByIdForUpdate(accountId).filter(Account::isActive)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account is not active"));
    }

    @Override
    @Transactional
    public void updateAvatar(UUID accountId, MultipartFile file) {
        lockActiveAccount(accountId);
        AvatarFile avatar = avatarUploadValidator.validate(file);
        changeAvatar(accountId, avatar);
    }

    @Override
    @Transactional
    public void deleteAvatar(UUID accountId) {
        lockActiveAccount(accountId);
        changeAvatar(accountId, null);
    }

    @Override
    public AvatarFile getAvatar(UUID viewerId, UUID accountId) {
        Account viewer = requireActiveAccount(viewerId);
        if (!viewerId.equals(accountId)) {
            Account owner = accountRepository.findById(accountId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
            if (!canViewAvatar(viewer, owner)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Avatar access denied");
            }
        }
        ReentrantLock lock = avatarLock(accountId);
        lock.lock();
        try {
            return avatarStorageService.load(accountId);
        } finally {
            lock.unlock();
        }
    }

    private Account requireActiveAccount(UUID id) {
        return accountRepository.findById(id)
                .filter(Account::isActive)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Account is not active"));
    }

    private boolean canViewAvatar(Account viewer, Account owner) {
        return switch (viewer.getRole()) {
            case ADMIN -> owner.getRole() == AccountRole.STUDENT || owner.getRole() == AccountRole.ADVISOR;
            case STUDENT -> owner.getRole() == AccountRole.ADVISOR && owner.isActive()
                    && advisorProfileRepository.existsByAccount_IdAndDepartment_Status(owner.getId(), CatalogStatus.ACTIVE);
            case ADVISOR -> owner.getRole() == AccountRole.STUDENT && owner.isActive()
                    && chatService.hasVisibleConversation(owner.getId(), viewer.getId());
        };
    }
}

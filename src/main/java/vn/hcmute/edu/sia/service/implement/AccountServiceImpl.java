package vn.hcmute.edu.sia.service.implement;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.internal.AvatarFile;
import vn.hcmute.edu.sia.dto.response.AccountProfileResponse;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.CatalogStatus;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.AdvisorProfileRepository;
import vn.hcmute.edu.sia.service.AccountService;
import vn.hcmute.edu.sia.service.AvatarStorageService;
import vn.hcmute.edu.sia.service.ChatService;
import vn.hcmute.edu.sia.validation.AvatarUploadValidator;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AccountServiceImpl implements AccountService {
    private final AccountRepository accountRepository;
    private final AdvisorProfileRepository advisorProfileRepository;
    private final ChatService chatService;
    private final AvatarStorageService avatarStorageService;
    private final AvatarUploadValidator avatarUploadValidator;

    @Override
    @Transactional(readOnly = true)
    public AccountProfileResponse getMyProfile(UUID accountId) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Account not found"
                ));

        return new AccountProfileResponse(
                account.getId(),
                account.getFullName(),
                account.getEmail(),
                account.getRole(),
                account.isPasswordChangeRequired()
        );
    }

    @Override
    public void updateAvatar(UUID accountId, MultipartFile file) {
        requireActiveAccount(accountId);
        AvatarFile avatar = avatarUploadValidator.validate(file);
        avatarStorageService.store(accountId, avatar);
    }

    @Override
    public void deleteAvatar(UUID accountId) {
        requireActiveAccount(accountId);
        avatarStorageService.delete(accountId);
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
        return avatarStorageService.load(accountId);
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

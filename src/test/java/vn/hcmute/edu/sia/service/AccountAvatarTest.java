package vn.hcmute.edu.sia.service;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import javax.imageio.ImageIO;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.internal.AvatarFile;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.CatalogStatus;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.AdvisorProfileRepository;
import vn.hcmute.edu.sia.repository.CohortRepository;
import vn.hcmute.edu.sia.repository.EducationSystemRepository;
import vn.hcmute.edu.sia.repository.MajorRepository;
import vn.hcmute.edu.sia.repository.StudentProfileRepository;
import vn.hcmute.edu.sia.service.implement.AccountServiceImpl;
import vn.hcmute.edu.sia.validation.AvatarUploadValidator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class AccountAvatarTest {
    private final AccountRepository accounts = mock(AccountRepository.class);
    private final AdvisorProfileRepository profiles = mock(AdvisorProfileRepository.class);
    private final ChatService chat = mock(ChatService.class);
    private final AvatarStorageService storage = mock(AvatarStorageService.class);
    private final AccountService service = new AccountServiceImpl(
            accounts, profiles, mock(StudentProfileRepository.class), mock(MajorRepository.class),
            mock(EducationSystemRepository.class), mock(CohortRepository.class),
            chat, storage, new AvatarUploadValidator());

    @ParameterizedTest
    @ValueSource(ints = {TransactionSynchronization.STATUS_ROLLED_BACK, TransactionSynchronization.STATUS_COMMITTED})
    void avatarLockAndRestoreFollowTransactionCompletion(int status) throws IOException {
        UUID id = account(AccountRole.STUDENT, AccountAccessStatus.ACTIVE);
        AvatarFile prior = new AvatarFile("image/png", image("png"));
        when(storage.load(id)).thenReturn(prior);
        java.util.concurrent.locks.ReentrantLock lock = ReflectionTestUtils.invokeMethod(service, "avatarLock", id);
        assertThat(lock).isNotNull();
        TransactionSynchronizationManager.initSynchronization();
        try {
            service.deleteAvatar(id);
            verify(storage).delete(id);
            assertThat(lock.isHeldByCurrentThread()).isTrue();
            var callbacks = TransactionSynchronizationManager.getSynchronizations();
            assertThat(callbacks).hasSize(1);
            callbacks.get(0).afterCompletion(status);
            assertThat(lock.isLocked()).isFalse();
            verify(storage, times(status == TransactionSynchronization.STATUS_ROLLED_BACK ? 1 : 0)).store(id, prior);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @ParameterizedTest
    @EnumSource(AccountRole.class)
    void activeAccountCanReplaceReadAndDeleteOwnAvatar(AccountRole role) throws IOException {
        UUID id = account(role, AccountAccessStatus.ACTIVE);
        byte[] bytes = image("png");
        service.updateAvatar(id, new MockMultipartFile("file", "photo.PNG", "image/png", bytes));
        verify(storage).store(eq(id), argThat(file -> file.mimeType().equals("image/png")
                && java.util.Arrays.equals(file.content(), bytes)));

        AvatarFile saved = new AvatarFile("image/png", bytes);
        when(storage.load(id)).thenReturn(saved);
        assertThat(service.getAvatar(id, id)).isEqualTo(saved);
        service.deleteAvatar(id);
        verify(storage).delete(id);
        verifyNoInteractions(profiles, chat);
    }

    @ParameterizedTest
    @ValueSource(strings = {"jpg", "JPEG"})
    void acceptsBothJpegExtensions(String extension) throws IOException {
        UUID id = account(AccountRole.STUDENT, AccountAccessStatus.ACTIVE);
        service.updateAvatar(id, new MockMultipartFile("file", "me." + extension, null, image("jpeg")));
        verify(storage).store(eq(id), argThat(file -> file.mimeType().equals("image/jpeg")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"png", "jpeg"})
    void missingImageEndNeverReplacesAvatar(String format) throws IOException {
        UUID id = account(AccountRole.STUDENT, AccountAccessStatus.ACTIVE);
        byte[] original = image(format);
        int missing = format.equals("png") ? 12 : 2;
        var file = new MockMultipartFile("file", "avatar." + format, "image/" + format,
                java.util.Arrays.copyOf(original, original.length - missing));

        assertThatThrownBy(() -> service.updateAvatar(id, file)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(storage);
    }

    @Test
    void invalidContentNeverReachesStorage() throws IOException {
        UUID id = account(AccountRole.ADVISOR, AccountAccessStatus.ACTIVE);
        byte[] png = image("png");
        for (var invalid : new MockMultipartFile[] {
                new MockMultipartFile("file", "empty.jpg", "image/jpeg", new byte[0]),
                new MockMultipartFile("file", "fake.jpg", "image/jpeg", new byte[] {1, 2}),
                new MockMultipartFile("file", "fake.jpeg", "image/jpeg", png),
                new MockMultipartFile("file", "fake.gif", "image/png", png),
                new MockMultipartFile("file", "broken.png", "image/png", java.util.Arrays.copyOf(png, 35)),
                new MockMultipartFile("file", "large.png", "image/png", new byte[2 * 1024 * 1024 + 1])
        }) {
            assertThatThrownBy(() -> service.updateAvatar(id, invalid)).isInstanceOf(IllegalArgumentException.class);
        }
        verifyNoInteractions(storage);
    }

    @Test
    void blockedAccountCannotUseAvatars() {
        UUID id = account(AccountRole.ADMIN, AccountAccessStatus.BLOCKED);
        assertThatThrownBy(() -> service.updateAvatar(id, null)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.deleteAvatar(id)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> service.getAvatar(id, id)).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(storage);
    }

    @Test
    void studentNeedsActiveAdvisorAndDepartment() {
        UUID student = account(AccountRole.STUDENT, AccountAccessStatus.ACTIVE);
        UUID advisor = account(AccountRole.ADVISOR, AccountAccessStatus.ACTIVE);
        denied(student, account(AccountRole.STUDENT, AccountAccessStatus.ACTIVE));
        denied(student, account(AccountRole.ADVISOR, AccountAccessStatus.BLOCKED));
        denied(student, advisor);
        when(profiles.existsByAccount_IdAndDepartment_Status(advisor, CatalogStatus.ACTIVE)).thenReturn(true);
        service.getAvatar(student, advisor);
        verify(storage).load(advisor);
    }

    @Test
    void advisorNeedsVisibleConversationWithStudent() {
        UUID student = account(AccountRole.STUDENT, AccountAccessStatus.ACTIVE);
        UUID advisor = account(AccountRole.ADVISOR, AccountAccessStatus.ACTIVE);
        denied(advisor, student);
        denied(advisor, account(AccountRole.ADMIN, AccountAccessStatus.ACTIVE));
        when(chat.hasVisibleConversation(student, advisor)).thenReturn(true);
        service.getAvatar(advisor, student);
        verify(storage).load(student);
    }

    @Test
    void adminCanReadOnlyManagedRolesAndSelf() {
        UUID admin = account(AccountRole.ADMIN, AccountAccessStatus.ACTIVE);
        denied(admin, account(AccountRole.ADMIN, AccountAccessStatus.ACTIVE));
        UUID student = account(AccountRole.STUDENT, AccountAccessStatus.BLOCKED);
        UUID advisor = account(AccountRole.ADVISOR, AccountAccessStatus.ACTIVE);
        service.getAvatar(admin, student);
        service.getAvatar(admin, advisor);
        verify(storage).load(student);
        verify(storage).load(advisor);
    }

    private void denied(UUID viewer, UUID owner) {
        assertThatThrownBy(() -> service.getAvatar(viewer, owner))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verifyNoInteractions(storage);
    }

    private UUID account(AccountRole role, AccountAccessStatus status) {
        UUID id = UUID.randomUUID();
        Account account = new Account("Test", "test@example.com", "hash", role, status, false);
        ReflectionTestUtils.setField(account, "id", id);
        when(accounts.findById(id)).thenReturn(Optional.of(account));
        when(accounts.findByIdForUpdate(id)).thenReturn(Optional.of(account));
        return id;
    }

    private byte[] image(String format) throws IOException {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), format, output);
        return output.toByteArray();
    }
}

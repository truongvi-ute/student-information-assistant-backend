package vn.hcmute.edu.sia.service.implement;

import java.time.Instant;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.response.NotificationResponse;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.DocumentRagRequest;
import vn.hcmute.edu.sia.entity.Notification;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.DocumentRequestStatus;
import vn.hcmute.edu.sia.enums.DocumentRequestType;
import vn.hcmute.edu.sia.enums.NotificationType;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.NotificationRepository;
import vn.hcmute.edu.sia.service.NotificationService;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {

    private final NotificationRepository notificationRepository;
    private final AccountRepository accountRepository;
    private final SimpMessagingTemplate messagingTemplate;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void notifySubmitted(DocumentRagRequest request) {
        boolean add = request.getRequestType() == DocumentRequestType.ADD;
        NotificationType type = add ? NotificationType.DOCUMENT_ADD_REQUESTED : NotificationType.DOCUMENT_DELETE_REQUESTED;
        String title = add ? "Yêu cầu thêm tài liệu mới" : "Yêu cầu ngừng sử dụng tài liệu";
        String content = request.getRequestedByAdvisor().getFullName()
                + (add ? " đề nghị thêm tài liệu “" : " đề nghị ngừng sử dụng tài liệu “")
                + request.getDocument().getTitle() + "”.";

        for (Account admin : accountRepository.findAllByRole(AccountRole.ADMIN)) {
            if (admin.isActive()) {
                saveAndSend(new Notification(admin, type, title, content, request.getId()));
            }
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void notifyReviewed(DocumentRagRequest request) {
        Account advisor = request.getRequestedByAdvisor();
        String document = "“" + request.getDocument().getTitle() + "”";
        if (request.getStatus() == DocumentRequestStatus.REJECTED) {
            String title = switch (request.getRequestType()) {
                case ADD -> "Yêu cầu thêm tài liệu bị từ chối";
                case DELETE -> "Yêu cầu ngừng sử dụng tài liệu bị từ chối";
                case UPDATE -> "Yêu cầu cập nhật tài liệu bị từ chối";
            };
            saveAndSend(new Notification(advisor, NotificationType.DOCUMENT_REQUEST_REJECTED, title,
                    "Tài liệu " + document + ". Lý do: " + request.getRejectionReason(), request.getId()));
        } else if (request.getRequestType() == DocumentRequestType.ADD) {
            saveAndSend(new Notification(advisor, NotificationType.DOCUMENT_ADD_APPROVED,
                    "Yêu cầu thêm tài liệu đã được duyệt", "Tài liệu " + document + " đã được chuyển sang bước xử lý.", request.getId()));
        } else {
            saveAndSend(new Notification(advisor, NotificationType.DOCUMENT_DELETE_APPROVED,
                    "Tài liệu đã ngừng sử dụng", "Tài liệu " + document + " đã được lưu trữ.", request.getId()));
        }
    }

    private void saveAndSend(Notification notification) {
        NotificationResponse response = NotificationResponse.from(notificationRepository.save(notification));
        String email = notification.getRecipient().getEmail();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    messagingTemplate.convertAndSendToUser(email, "/queue/notifications", response);
                } catch (RuntimeException exception) {
                    log.warn("Could not deliver notification {}", response.id(), exception);
                }
            }
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Page<NotificationResponse> getNotifications(UUID recipientId, int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid page or size.");
        }
        return notificationRepository.findByRecipientIdOrderByCreatedAtDescIdDesc(recipientId, PageRequest.of(page, size))
                .map(NotificationResponse::from);
    }

    @Override
    @Transactional(readOnly = true)
    public long countUnread(UUID recipientId) {
        return notificationRepository.countByRecipientIdAndReadFalse(recipientId);
    }

    @Override
    @Transactional
    public void markAsRead(UUID recipientId, UUID id) {
        Notification notification = notificationRepository.findByIdAndRecipientId(id, recipientId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Notification was not found"));
        notification.markAsRead();
    }

    @Override
    @Transactional
    public void markAllAsRead(UUID recipientId) {
        notificationRepository.markAllAsRead(recipientId, Instant.now());
    }
}

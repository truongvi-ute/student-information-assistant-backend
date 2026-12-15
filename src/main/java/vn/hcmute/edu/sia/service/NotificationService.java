package vn.hcmute.edu.sia.service;

import java.util.UUID;

import org.springframework.data.domain.Page;
import vn.hcmute.edu.sia.dto.response.NotificationResponse;
import vn.hcmute.edu.sia.entity.DocumentRagRequest;

public interface NotificationService {
    void notifySubmitted(DocumentRagRequest request);
    void notifyReviewed(DocumentRagRequest request);
    Page<NotificationResponse> getNotifications(UUID recipientId, int page, int size);
    long countUnread(UUID recipientId);
    void markAsRead(UUID recipientId, UUID id);
    void markAllAsRead(UUID recipientId);
}

package vn.hcmute.edu.sia.dto.response;

import java.time.Instant;

public record ChatMessageEvent(
        String messageId,
        String conversationId,
        String clientMessageId,
        String senderId,
        String recipientId,
        String message,
        String type,
        String messageType,
        Instant createdAt
) {
    public static ChatMessageEvent chat(
            String messageId,
            String conversationId,
            String clientMessageId,
            String senderId,
            String recipientId,
            String message,
            Instant createdAt
    ) {
        return chat(
                messageId,
                conversationId,
                clientMessageId,
                senderId,
                recipientId,
                message,
                "TEXT",
                createdAt
        );
    }

    public static ChatMessageEvent chat(
            String messageId,
            String conversationId,
            String clientMessageId,
            String senderId,
            String recipientId,
            String message,
            String messageType,
            Instant createdAt
    ) {
        String resolvedMessageType = (messageType == null || messageType.isBlank()) ? "TEXT" : messageType;
        return new ChatMessageEvent(
                messageId,
                conversationId,
                clientMessageId,
                senderId,
                recipientId,
                message,
                "CHAT",
                resolvedMessageType,
                createdAt
        );
    }
}

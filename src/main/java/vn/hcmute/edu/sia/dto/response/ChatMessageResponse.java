package vn.hcmute.edu.sia.dto.response;

import java.time.Instant;

public record ChatMessageResponse(
        String messageId,
        String conversationId,
        String clientMessageId,
        String senderId,
        String recipientId,
        String message,
        String messageType,
        ForwardedAiContextResponse forwardedContext,
        Instant createdAt
) {
    public ChatMessageResponse(
            String messageId,
            String conversationId,
            String clientMessageId,
            String senderId,
            String recipientId,
            String message,
            Instant createdAt
    ) {
        this(messageId, conversationId, clientMessageId, senderId, recipientId, message, "TEXT", null, createdAt);
    }

    public ChatMessageResponse(
            String messageId,
            String conversationId,
            String clientMessageId,
            String senderId,
            String recipientId,
            String message,
            String messageType,
            Instant createdAt
    ) {
        this(messageId, conversationId, clientMessageId, senderId, recipientId, message, messageType, null, createdAt);
    }
}

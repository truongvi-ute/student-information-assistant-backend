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
        ForwardedAiContextResponse forwardedContext,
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
                null,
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
        return chat(
                messageId,
                conversationId,
                clientMessageId,
                senderId,
                recipientId,
                message,
                messageType,
                null,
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
            ForwardedAiContextResponse forwardedContext,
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
                forwardedContext,
                createdAt
        );
    }
}

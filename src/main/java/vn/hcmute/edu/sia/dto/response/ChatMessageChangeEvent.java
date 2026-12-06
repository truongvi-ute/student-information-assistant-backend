package vn.hcmute.edu.sia.dto.response;

import java.time.Instant;
import java.util.Objects;

public record ChatMessageChangeEvent(
        String eventType,
        String messageId,
        String conversationId,
        String actorId,
        String partnerId,
        Instant occurredAt
) {
    public static final String EVENT_MESSAGE_HIDDEN = "MESSAGE_HIDDEN";
    public static final String EVENT_MESSAGE_RECALLED = "MESSAGE_RECALLED";

    public static ChatMessageChangeEvent hidden(
            String messageId,
            String conversationId,
            String actorId,
            String partnerId,
            Instant occurredAt
    ) {
        return new ChatMessageChangeEvent(
                EVENT_MESSAGE_HIDDEN,
                Objects.requireNonNull(messageId, "Message ID must not be null"),
                Objects.requireNonNull(conversationId, "Conversation ID must not be null"),
                Objects.requireNonNull(actorId, "Actor ID must not be null"),
                Objects.requireNonNull(partnerId, "Partner ID must not be null"),
                occurredAt
        );
    }

    public static ChatMessageChangeEvent recalled(
            String messageId,
            String conversationId,
            String actorId,
            String partnerId,
            Instant occurredAt
    ) {
        return new ChatMessageChangeEvent(
                EVENT_MESSAGE_RECALLED,
                Objects.requireNonNull(messageId, "Message ID must not be null"),
                Objects.requireNonNull(conversationId, "Conversation ID must not be null"),
                Objects.requireNonNull(actorId, "Actor ID must not be null"),
                Objects.requireNonNull(partnerId, "Partner ID must not be null"),
                occurredAt
        );
    }
}

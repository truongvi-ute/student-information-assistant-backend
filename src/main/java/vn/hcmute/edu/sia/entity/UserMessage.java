package vn.hcmute.edu.sia.entity;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.TypeAlias;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.MessageSenderType;

@Document(collection = "messages")
@TypeAlias("USER_MESSAGE")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserMessage extends ChatMessage {

    public static final int MAX_CONTENT_LENGTH = 2000;
    public static final int MAX_CLIENT_MESSAGE_ID_LENGTH = 128;
    public static final Duration RECALL_WINDOW = Duration.ofSeconds(120);
    public static final String MESSAGE_TYPE_FORWARDED_AI = "FORWARDED_AI";
    public static final int MAX_FORWARD_NOTE_LENGTH = 500;
    public static final String DEFAULT_FORWARD_CONTENT = "Đã chuyển tiếp câu trả lời từ Trợ lý AI";

    @Field("sender_user_id")
    private String senderUserId;

    @Field("client_message_id")
    private String clientMessageId;

    @Field("sender_hidden_at")
    private Instant senderHiddenAt;

    @Field("forwarded_context.source_conversation_id")
    private String sourceConversationId;

    @Field("forwarded_context.source_question_message_id")
    private String sourceQuestionMessageId;

    @Field("forwarded_context.source_ai_message_id")
    private String sourceAiMessageId;

    @Field("forwarded_context.question")
    private String forwardedQuestion;

    @Field("forwarded_context.answer")
    private String forwardedAnswer;

    public UserMessage(
            String conversationId,
            UUID senderUserId,
            AccountRole senderRole,
            String content
    ) {
        this(conversationId, senderUserId, senderRole, content, null);
    }

    public UserMessage(
            String conversationId,
            UUID senderUserId,
            AccountRole senderRole,
            String content,
            String clientMessageId
    ) {
        this(
                conversationId,
                senderUserId,
                senderRole,
                content,
                MAX_CONTENT_LENGTH,
                "TEXT",
                clientMessageId
        );
    }

    protected UserMessage(
            String conversationId,
            UUID senderUserId,
            AccountRole senderRole,
            String content,
            int maxContentLength,
            String messageType,
            String clientMessageId
    ) {
        super(
                conversationId,
                resolveSenderType(senderUserId, senderRole),
                content,
                maxContentLength,
                messageType
        );
        this.senderUserId = senderUserId.toString();
        this.clientMessageId = normalizeClientMessageId(clientMessageId);
    }

    public static UserMessage forwardedAi(
            String conversationId,
            UUID studentId,
            String note,
            String sourceConversationId,
            String sourceQuestionMessageId,
            String sourceAiMessageId,
            String question,
            String answer,
            String clientMessageId
    ) {
        String normalizedClientMessageId = normalizeClientMessageId(clientMessageId);
        if (normalizedClientMessageId == null) {
            throw new IllegalArgumentException("Client message ID must not be blank");
        }
        String resolvedContent;
        if (note != null && !note.isBlank()) {
            String stripped = note.strip();
            if (stripped.codePointCount(0, stripped.length()) > MAX_FORWARD_NOTE_LENGTH) {
                throw new IllegalArgumentException(
                        "Forward note must not exceed " + MAX_FORWARD_NOTE_LENGTH + " characters"
                );
            }
            resolvedContent = stripped;
        } else {
            resolvedContent = DEFAULT_FORWARD_CONTENT;
        }

        UserMessage message = new UserMessage(
                conversationId,
                studentId,
                AccountRole.STUDENT,
                resolvedContent,
                MAX_FORWARD_NOTE_LENGTH,
                MESSAGE_TYPE_FORWARDED_AI,
                normalizedClientMessageId
        );
        message.sourceConversationId = requireNonBlank(sourceConversationId, "Source conversation ID must not be blank");
        message.sourceQuestionMessageId = requireNonBlank(
                sourceQuestionMessageId,
                "Source question message ID must not be blank"
        );
        message.sourceAiMessageId = requireNonBlank(sourceAiMessageId, "Source AI message ID must not be blank");
        message.forwardedQuestion = requireNonBlank(question, "Forwarded question must not be blank");
        message.forwardedAnswer = requireNonBlank(answer, "Forwarded answer must not be blank");
        return message;
    }

    private static String requireNonBlank(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.strip();
    }

    public boolean isOwnedBy(UUID userId) {
        return userId != null && userId.toString().equals(this.senderUserId);
    }

    public boolean isHiddenForSender() {
        return this.senderHiddenAt != null;
    }

    public boolean isRecalled() {
        return isDeleted();
    }

    public boolean isWithinRecallWindow(Instant now) {
        if (now == null || getCreatedAt() == null) {
            return false;
        }
        return !now.isAfter(getCreatedAt().plus(RECALL_WINDOW));
    }

    public static String normalizeClientMessageId(String clientMessageId) {
        if (clientMessageId == null || clientMessageId.isBlank()) {
            return null;
        }
        String normalized = clientMessageId.strip();
        if (normalized.length() > MAX_CLIENT_MESSAGE_ID_LENGTH) {
            throw new IllegalArgumentException(
                    "Client message ID must not exceed " + MAX_CLIENT_MESSAGE_ID_LENGTH + " characters"
            );
        }
        return normalized;
    }

    private static MessageSenderType resolveSenderType(
            UUID senderUserId,
            AccountRole senderRole
    ) {
        if (senderUserId == null) {
            throw new IllegalArgumentException("Sender ID must not be null");
        }
        if (senderRole == AccountRole.STUDENT) {
            return MessageSenderType.STUDENT;
        }
        if (senderRole == AccountRole.ADVISOR) {
            return MessageSenderType.ADVISOR;
        }
        throw new IllegalArgumentException("Only students and advisors can send user messages");
    }
}

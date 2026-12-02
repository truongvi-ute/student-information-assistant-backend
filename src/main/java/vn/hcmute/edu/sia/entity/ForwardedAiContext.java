package vn.hcmute.edu.sia.entity;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.mongodb.core.mapping.Field;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ForwardedAiContext {

    @Field("source_conversation_id")
    private String sourceConversationId;

    @Field("source_question_message_id")
    private String sourceQuestionMessageId;

    @Field("source_ai_message_id")
    private String sourceAiMessageId;

    @Field("question")
    private String question;

    @Field("answer")
    private String answer;

    public ForwardedAiContext(
            String sourceConversationId,
            String sourceQuestionMessageId,
            String sourceAiMessageId,
            String question,
            String answer
    ) {
        this.sourceConversationId = requireNonBlank(sourceConversationId, "Source conversation ID must not be blank");
        this.sourceQuestionMessageId = requireNonBlank(
                sourceQuestionMessageId,
                "Source question message ID must not be blank"
        );
        this.sourceAiMessageId = requireNonBlank(sourceAiMessageId, "Source AI message ID must not be blank");
        this.question = requireNonBlank(question, "Forwarded question must not be blank");
        this.answer = requireNonBlank(answer, "Forwarded answer must not be blank");
    }

    private static String requireNonBlank(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
        return value.strip();
    }
}

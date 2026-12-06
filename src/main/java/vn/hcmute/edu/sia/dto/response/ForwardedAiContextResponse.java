package vn.hcmute.edu.sia.dto.response;

import vn.hcmute.edu.sia.entity.UserMessage;

public record ForwardedAiContextResponse(
        String sourceConversationId,
        String sourceQuestionMessageId,
        String sourceAiMessageId,
        String question,
        String answer
) {
    public static ForwardedAiContextResponse from(UserMessage message) {
        if (message == null || message.getSourceAiMessageId() == null) {
            return null;
        }
        return new ForwardedAiContextResponse(
                message.getSourceConversationId(),
                message.getSourceQuestionMessageId(),
                message.getSourceAiMessageId(),
                message.getForwardedQuestion(),
                message.getForwardedAnswer()
        );
    }
}

package vn.hcmute.edu.sia.dto.response;

import vn.hcmute.edu.sia.entity.ForwardedAiContext;

public record ForwardedAiContextResponse(
        String sourceConversationId,
        String sourceQuestionMessageId,
        String sourceAiMessageId,
        String question,
        String answer
) {
    public static ForwardedAiContextResponse from(ForwardedAiContext context) {
        if (context == null) {
            return null;
        }
        return new ForwardedAiContextResponse(
                context.getSourceConversationId(),
                context.getSourceQuestionMessageId(),
                context.getSourceAiMessageId(),
                context.getQuestion(),
                context.getAnswer()
        );
    }
}

package vn.hcmute.edu.sia.dto.response;

import java.time.Instant;

public record ClearConversationResponse(
        String conversationId,
        String partnerId,
        Instant clearedAt
) {}

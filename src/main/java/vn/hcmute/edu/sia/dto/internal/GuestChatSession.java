package vn.hcmute.edu.sia.dto.internal;

import java.util.List;

public record GuestChatSession(
        int usedTurns,
        List<AiServiceChatHistoryMessage> history
) {
    public GuestChatSession {
        history = history != null ? List.copyOf(history) : List.of();
    }
}

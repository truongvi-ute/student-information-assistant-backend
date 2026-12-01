package vn.hcmute.edu.sia.dto.response;

public record GuestChatTurnResponse(
        AiMessageResponse studentMessage,
        AiMessageResponse aiMessage,
        int usedTurns,
        int maxTurns,
        int remainingTurns
) {}

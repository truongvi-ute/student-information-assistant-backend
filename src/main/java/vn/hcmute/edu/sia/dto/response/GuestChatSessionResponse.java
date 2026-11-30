package vn.hcmute.edu.sia.dto.response;

public record GuestChatSessionResponse(
        boolean active,
        int usedTurns,
        int maxTurns,
        int remainingTurns
) {}

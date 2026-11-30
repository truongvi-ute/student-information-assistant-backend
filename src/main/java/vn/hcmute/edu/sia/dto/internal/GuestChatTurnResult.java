package vn.hcmute.edu.sia.dto.internal;

import vn.hcmute.edu.sia.dto.response.GuestChatTurnResponse;

public record GuestChatTurnResult(
        String sessionId,
        GuestChatTurnResponse response
) {}

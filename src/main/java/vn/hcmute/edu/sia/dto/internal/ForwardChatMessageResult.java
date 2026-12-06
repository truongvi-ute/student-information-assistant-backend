package vn.hcmute.edu.sia.dto.internal;

import vn.hcmute.edu.sia.dto.response.ChatMessageResponse;

public record ForwardChatMessageResult(
        ChatMessageResponse message,
        boolean created
) {
    public static ForwardChatMessageResult created(ChatMessageResponse message) {
        return new ForwardChatMessageResult(message, true);
    }

    public static ForwardChatMessageResult replayed(ChatMessageResponse message) {
        return new ForwardChatMessageResult(message, false);
    }
}

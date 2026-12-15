package vn.hcmute.edu.sia.security;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.Test;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatSessionRegistryTest {

    @Test
    void failedCloseStillStopsChatMessagesAndAllowsDisconnect() throws Exception {
        var registry = new ChatSessionRegistry();
        var handler = registry.decorate(mock(WebSocketHandler.class));
        var socket = mock(WebSocketSession.class);
        var accountId = UUID.randomUUID();
        var attributes = new ConcurrentHashMap<String, Object>();
        attributes.put(ChatSessionRegistry.ACCOUNT_ID, accountId);
        when(socket.getAttributes()).thenReturn(attributes);
        when(socket.getId()).thenReturn("chat-1");
        doThrow(new IOException("Close failed")).when(socket).close(CloseStatus.POLICY_VIOLATION);
        handler.afterConnectionEstablished(socket);

        var channel = mock(MessageChannel.class);
        var message = MessageBuilder.withPayload("message")
                .setHeader(SimpMessageHeaderAccessor.SESSION_ID_HEADER, "chat-1")
                .setHeader(SimpMessageHeaderAccessor.MESSAGE_TYPE_HEADER, SimpMessageType.MESSAGE)
                .build();
        assertThat(registry.preSend(message, channel)).isSameAs(message);
        assertThat(registry.closeAll(accountId)).isFalse();
        assertThat(registry.preSend(message, channel)).isNull();

        var disconnect = MessageBuilder.fromMessage(message)
                .setHeader(SimpMessageHeaderAccessor.MESSAGE_TYPE_HEADER, SimpMessageType.DISCONNECT)
                .build();
        assertThat(registry.preSend(disconnect, channel)).isSameAs(disconnect);
        handler.afterConnectionClosed(socket, CloseStatus.NORMAL);
    }
}

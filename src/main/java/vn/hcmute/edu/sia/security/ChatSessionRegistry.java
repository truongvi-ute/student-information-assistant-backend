package vn.hcmute.edu.sia.security;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketHandlerDecoratorFactory;

@Slf4j
@Component
public class ChatSessionRegistry implements WebSocketHandlerDecoratorFactory {

    static final String ACCOUNT_ID = "chatAccountId";
    private final Map<String, WebSocketSession> sessions = new ConcurrentHashMap<>();

    @Override
    public WebSocketHandler decorate(WebSocketHandler handler) {
        return new WebSocketHandlerDecorator(handler) {
            @Override
            public void afterConnectionEstablished(WebSocketSession session) throws Exception {
                sessions.put(session.getId(), session);
                try {
                    super.afterConnectionEstablished(session);
                } catch (Exception exception) {
                    sessions.remove(session.getId(), session);
                    throw exception;
                }
            }

            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
                sessions.remove(session.getId(), session);
                super.afterConnectionClosed(session, status);
            }
        };
    }

    public boolean closeAll(UUID accountId) {
        boolean closed = true;
        for (WebSocketSession session : sessions.values()) {
            try {
                if (accountId.equals(session.getAttributes().get(ACCOUNT_ID))) {
                    session.close(CloseStatus.POLICY_VIOLATION);
                }
            } catch (IOException | RuntimeException exception) {
                closed = false;
                log.warn("Could not close chat session for account {}", accountId, exception);
            }
        }
        return closed;
    }
}

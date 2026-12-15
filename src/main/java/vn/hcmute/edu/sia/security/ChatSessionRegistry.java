package vn.hcmute.edu.sia.security;

import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;
import org.springframework.web.socket.handler.WebSocketHandlerDecoratorFactory;

@Slf4j
@Component
public class ChatSessionRegistry implements WebSocketHandlerDecoratorFactory, ChannelInterceptor {

    static final String ACCOUNT_ID = "chatAccountId";
    static final String FAMILY_ID = "chatFamilyId";
    static final String PRINCIPAL = "chatPrincipal";
    private static final String REVOKED = "chatSessionRevoked";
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

    public void closeAfterCommit(UUID accountId, String newPasswordHash) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                // Phiên đăng nhập bằng mật khẩu mới có thể đã kết nối trước khi callback chạy.
                boolean closed = closeMatching(attributes -> {
                    if (!accountId.equals(attributes.get(ACCOUNT_ID))) {
                        return false;
                    }
                    return !(attributes.get(PRINCIPAL) instanceof AccountPrincipal principal)
                            || !newPasswordHash.equals(principal.getPassword());
                });
                if (!closed) {
                    log.warn("Some revoked chat connections could not be closed for account {}", accountId);
                }
            }
        });
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        var headers = message.getHeaders();
        String sessionId = SimpMessageHeaderAccessor.getSessionId(headers);
        if (sessionId == null || SimpMessageHeaderAccessor.getMessageType(headers) == SimpMessageType.DISCONNECT) {
            return message;
        }
        WebSocketSession session = sessions.get(sessionId);
        if (session != null && Boolean.TRUE.equals(session.getAttributes().get(REVOKED))) {
            return null;
        }
        return message;
    }

    public boolean closeAll(UUID accountId) {
        return closeMatching(attributes -> accountId.equals(attributes.get(ACCOUNT_ID)));
    }

    public void closeFamily(String familyId) {
        closeMatching(attributes -> familyId.equals(attributes.get(FAMILY_ID)));
    }

    private boolean closeMatching(Predicate<Map<String, Object>> matches) {
        boolean closed = true;
        for (WebSocketSession session : sessions.values()) {
            try {
                if (matches.test(session.getAttributes())) {
                    // Chặn cả hai chiều kể cả khi kết nối không đóng được ngay.
                    session.getAttributes().put(REVOKED, true);
                    session.close(CloseStatus.POLICY_VIOLATION);
                }
            } catch (IOException | RuntimeException exception) {
                closed = false;
                log.warn("Could not close revoked chat session", exception);
            }
        }
        return closed;
    }
}

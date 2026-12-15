package vn.hcmute.edu.sia.security;

import java.util.Set;
import java.util.UUID;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;

import io.jsonwebtoken.JwtException;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.repository.AccountRepository;

@Component
public class StompAuthenticationInterceptor implements ChannelInterceptor {

    private static final String BEARER_PREFIX = "Bearer ";
    private static final String NOTIFICATIONS = "/user/queue/notifications";
    private static final Set<String> CHAT_QUEUES = Set.of(
            "/user/queue/messages", "/user/queue/read-receipts", "/user/queue/message-changes",
            "/user/queue/conversation-cleared", "/user/queue/errors"
    );

    private final JwtService jwtService;
    private final AccountRepository accountRepository;

    public StompAuthenticationInterceptor(
            JwtService jwtService,
            AccountRepository accountRepository
    ) {
        this.jwtService = jwtService;
        this.accountRepository = accountRepository;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor =
                MessageHeaderAccessor.getAccessor(
                        message,
                        StompHeaderAccessor.class
                );

        if (accessor == null || accessor.getCommand() == null) {
            return message;
        }

        StompCommand command = accessor.getCommand();
        if (command == StompCommand.DISCONNECT || command == StompCommand.UNSUBSCRIBE) {
            return message;
        }

        if (command != StompCommand.CONNECT && command != StompCommand.STOMP) {
            validateAuthorizedSession(accessor);
            String destination = accessor.getDestination();
            if (command == StompCommand.SEND) {
                if (destination == null || !destination.startsWith("/app/") || destination.contains("..")) {
                    throw new AccessDeniedException("Invalid STOMP SEND destination.");
                }
                return message;
            }
            if (command == StompCommand.SUBSCRIBE) {
                if (destination == null || (!NOTIFICATIONS.equals(destination) && !CHAT_QUEUES.contains(destination))) {
                    throw new AccessDeniedException("Invalid STOMP SUBSCRIBE destination.");
                }
                return message;
            }
            throw new AccessDeniedException("Unsupported STOMP command.");
        }

        String authorization =
                accessor.getFirstNativeHeader("Authorization");

        if (authorization == null
                || !authorization.startsWith(BEARER_PREFIX)) {
            throw new AccessDeniedException("Missing bearer token.");
        }

        String token = authorization.substring(BEARER_PREFIX.length());

        Account account;
        var attributes = accessor.getSessionAttributes();
        try {
            var session = jwtService.parseAccessToken(token);
            UUID accountId = session.accountId();
            // Gắn ID trước khi đọc trạng thái để không bỏ sót phiên đang kết nối lúc Admin khóa.
            if (attributes != null) {
                if (attributes.putIfAbsent(ChatSessionRegistry.ACCOUNT_ID, accountId) != null) {
                    throw new AccessDeniedException("STOMP session already connected.");
                }
                attributes.put(ChatSessionRegistry.FAMILY_ID, session.familyId());
            }
            account = accountRepository.findById(accountId)
                    .orElseThrow(() ->
                            new AccessDeniedException("Account not found.")
                    );
            jwtService.validateSession(session, account);
        } catch (JwtException | IllegalArgumentException exception) {
            throw new AccessDeniedException("Invalid bearer token.");
        }

        if (account.getAccessStatus() == AccountAccessStatus.BLOCKED) {
            throw new AccessDeniedException("Account is blocked.");
        }

        if (account.getRole() != AccountRole.STUDENT && account.isPasswordChangeRequired()) {
            throw new AccessDeniedException(
                    "Password change is required before connecting."
            );
        }

        AccountPrincipal principal = new AccountPrincipal(account);
        if (attributes != null) {
            attributes.put(ChatSessionRegistry.PRINCIPAL, principal);
        }

        var authentication =
                new UsernamePasswordAuthenticationToken(
                        principal,
                        null,
                        principal.getAuthorities()
                );

        accessor.setUser(authentication);

        return message;
    }

    private void validateAuthorizedSession(StompHeaderAccessor accessor) {
        if (!(accessor.getUser() instanceof Authentication authentication)
                || !(authentication.getPrincipal() instanceof AccountPrincipal principal)) {
            throw new AccessDeniedException("Unauthenticated STOMP session.");
        }

        boolean isAdvisor = false;
        boolean isStudent = false;
        boolean isAdmin = false;
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            String role = authority.getAuthority();
            if ("ROLE_ADVISOR".equals(role)) {
                isAdvisor = true;
            } else if ("ROLE_STUDENT".equals(role)) {
                isStudent = true;
            } else if ("ROLE_ADMIN".equals(role)) {
                isAdmin = true;
            }
        }

        if ((isAdmin || isAdvisor) && principal.isPasswordChangeRequired()) {
            throw new AccessDeniedException("Password change is required before using WebSocket.");
        }

        if (accessor.getCommand() == StompCommand.SUBSCRIBE && NOTIFICATIONS.equals(accessor.getDestination())) {
            if (!isAdmin && !isAdvisor) {
                throw new AccessDeniedException("Only admins and advisors can receive document notifications.");
            }
        } else if (!isAdvisor && !isStudent) {
            throw new AccessDeniedException("Only advisors and students can use chat.");
        }
    }
}

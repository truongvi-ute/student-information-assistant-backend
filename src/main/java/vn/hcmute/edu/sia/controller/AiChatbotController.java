package vn.hcmute.edu.sia.controller;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.internal.GuestChatTurnResult;
import vn.hcmute.edu.sia.dto.request.CreateAiConversationRequest;
import vn.hcmute.edu.sia.dto.request.SendAiMessageRequest;
import vn.hcmute.edu.sia.dto.response.AiChatbotHistoryResponse;
import vn.hcmute.edu.sia.dto.response.AiChatbotTurnResponse;
import vn.hcmute.edu.sia.dto.response.AiConversationResponse;
import vn.hcmute.edu.sia.dto.response.GuestChatSessionResponse;
import vn.hcmute.edu.sia.dto.response.GuestChatTurnResponse;
import vn.hcmute.edu.sia.security.AccountPrincipal;
import vn.hcmute.edu.sia.service.AiChatbotService;

@RestController
@RequestMapping("/api/chat/ai")
public class AiChatbotController {

    private static final String GUEST_COOKIE_PATH = "/api/chat/ai/guest";

    private final AiChatbotService aiChatbotService;
    private final String guestCookieName;
    private final boolean cookieSecure;
    private final String cookieSameSite;
    private final String frontendOrigin;

    public AiChatbotController(
            AiChatbotService aiChatbotService,
            @Value("${app.guest-chat.cookie-name:guest_chat_session}") String guestCookieName,
            @Value("${app.auth.refresh-cookie-secure}") boolean cookieSecure,
            @Value("${app.auth.refresh-cookie-same-site}") String cookieSameSite,
            @Value("${app.frontend-origin}") String frontendOrigin
    ) {
        this.aiChatbotService = aiChatbotService;
        this.guestCookieName = guestCookieName;
        this.cookieSecure = cookieSecure;
        this.cookieSameSite = cookieSameSite;
        this.frontendOrigin = frontendOrigin;
        if (!"Lax".equalsIgnoreCase(cookieSameSite)
                && !"Strict".equalsIgnoreCase(cookieSameSite)
                && !"None".equalsIgnoreCase(cookieSameSite)) {
            throw new IllegalArgumentException("Guest chat cookie SameSite must be Lax, Strict, or None.");
        }
        if ("None".equalsIgnoreCase(cookieSameSite) && !cookieSecure) {
            throw new IllegalArgumentException("A SameSite=None guest chat cookie must be Secure.");
        }
    }

    @GetMapping("/guest/session")
    public ResponseEntity<GuestChatSessionResponse> getGuestSession(
            HttpServletRequest httpRequest
    ) {
        String sessionId = readGuestSessionCookie(httpRequest);
        GuestChatSessionResponse response = aiChatbotService.getGuestSession(sessionId);
        if (sessionId != null && !response.active()) {
            return ResponseEntity.ok()
                    .header(HttpHeaders.SET_COOKIE, expiredGuestSessionCookie().toString())
                    .body(response);
        }
        return ResponseEntity.ok(response);
    }

    @PostMapping("/guest/messages")
    public ResponseEntity<GuestChatTurnResponse> askGuestQuestion(
            @RequestHeader(value = "Origin", required = false) String origin,
            HttpServletRequest httpRequest,
            @Valid @RequestBody SendAiMessageRequest request
    ) {
        requireTrustedOrigin(origin);
        String sessionId = readGuestSessionCookie(httpRequest);
        GuestChatTurnResult result = aiChatbotService.askGuestQuestion(sessionId, request);
        ResponseCookie cookie = guestSessionCookie(result.sessionId());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie.toString())
                .body(result.response());
    }

    @PostMapping("/conversations")
    @ResponseStatus(HttpStatus.CREATED)
    public AiConversationResponse createConversation(
            @AuthenticationPrincipal AccountPrincipal currentUser,
            @Valid @RequestBody(required = false) CreateAiConversationRequest request
    ) {
        UUID studentId = requireAccountId(currentUser);
        return aiChatbotService.createConversation(studentId, request);
    }

    @GetMapping("/conversations")
    public List<AiConversationResponse> getConversations(
            @AuthenticationPrincipal AccountPrincipal currentUser
    ) {
        UUID studentId = requireAccountId(currentUser);
        return aiChatbotService.getConversations(studentId);
    }

    @GetMapping("/conversations/{conversationId}/messages")
    public AiChatbotHistoryResponse getMessages(
            @AuthenticationPrincipal AccountPrincipal currentUser,
            @PathVariable String conversationId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "30") int size
    ) {
        UUID studentId = requireAccountId(currentUser);
        return aiChatbotService.getMessages(studentId, conversationId, page, size);
    }

    @PostMapping("/conversations/{conversationId}/messages")
    public AiChatbotTurnResponse askQuestion(
            @AuthenticationPrincipal AccountPrincipal currentUser,
            @PathVariable String conversationId,
            @Valid @RequestBody SendAiMessageRequest request
    ) {
        UUID studentId = requireAccountId(currentUser);
        return aiChatbotService.askQuestion(studentId, conversationId, request);
    }

    @DeleteMapping("/conversations/{conversationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteConversation(
            @AuthenticationPrincipal AccountPrincipal currentUser,
            @PathVariable String conversationId
    ) {
        UUID studentId = requireAccountId(currentUser);
        aiChatbotService.deleteConversation(studentId, conversationId);
    }

    private UUID requireAccountId(AccountPrincipal currentUser) {
        if (currentUser == null || currentUser.getAccountId() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not authenticated");
        }
        return currentUser.getAccountId();
    }

    private String readGuestSessionCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        return Arrays.stream(cookies)
                .filter(cookie -> guestCookieName.equals(cookie.getName()))
                .map(Cookie::getValue)
                .findFirst()
                .orElse(null);
    }

    private ResponseCookie guestSessionCookie(String value) {
        return ResponseCookie.from(guestCookieName, value)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite(cookieSameSite)
                .path(GUEST_COOKIE_PATH)
                .build();
    }

    private ResponseCookie expiredGuestSessionCookie() {
        return ResponseCookie.from(guestCookieName, "")
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite(cookieSameSite)
                .path(GUEST_COOKIE_PATH)
                .maxAge(Duration.ZERO)
                .build();
    }

    private void requireTrustedOrigin(String origin) {
        if (!frontendOrigin.equals(origin)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Request origin is not allowed.");
        }
    }
}

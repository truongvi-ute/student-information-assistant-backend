package vn.hcmute.edu.sia.controller;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import vn.hcmute.edu.sia.dto.internal.ForwardChatMessageResult;
import vn.hcmute.edu.sia.dto.request.ForwardAiMessageRequest;
import vn.hcmute.edu.sia.dto.response.ClearConversationResponse;
import vn.hcmute.edu.sia.exception.GlobalExceptionHandler;
import vn.hcmute.edu.sia.security.AccountPrincipal;
import vn.hcmute.edu.sia.service.ChatService;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ChatConversationControllerTest {

    private static final String CLEAR_URL = "/api/chat/conversations/{id}/for-me";
    private final ChatService chatService = mock(ChatService.class);
    private final UUID accountId = UUID.randomUUID();
    private final UUID partnerId = UUID.randomUUID();
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new ChatConversationController(chatService), new ChatMessageController(chatService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
        AccountPrincipal principal = mock(AccountPrincipal.class);
        when(principal.getAccountId()).thenReturn(accountId);
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(principal, null));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void clearConversation_FirstClearReturnsServerTimestamp() throws Exception {
        Instant now = Instant.parse("2026-12-01T08:00:00.123Z");
        when(chatService.clearConversation(accountId, "conv-1", null))
                .thenReturn(new ClearConversationResponse("conv-1", partnerId.toString(), now));

        mockMvc.perform(delete(CLEAR_URL, "conv-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationId").value("conv-1"))
                .andExpect(jsonPath("$.partnerId").value(partnerId.toString()))
                .andExpect(jsonPath("$.clearedAt").value(now.toString()));
    }

    @Test
    void clearConversation_PassesPreviousTimestampToService() throws Exception {
        Instant previous = Instant.parse("2026-12-01T08:00:00.123Z");
        Instant next = previous.plusMillis(1);
        when(chatService.clearConversation(accountId, "conv-1", previous))
                .thenReturn(new ClearConversationResponse("conv-1", partnerId.toString(), next));

        mockMvc.perform(delete(CLEAR_URL, "conv-1").param("expectedClearedAt", previous.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clearedAt").value(next.toString()));
    }

    @Test
    void clearConversation_InvalidTimestampReturnsBadRequest() throws Exception {
        mockMvc.perform(delete(CLEAR_URL, "conv-1").param("expectedClearedAt", "invalid"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(chatService);
    }

    @Test
    void clearConversation_MissingPrincipalReturnsUnauthorized() throws Exception {
        SecurityContextHolder.clearContext();
        mockMvc.perform(delete(CLEAR_URL, "conv-1")).andExpect(status().isUnauthorized());
        verifyNoInteractions(chatService);
    }

    @Test
    void forwardAiMessage_ClearedDuringSendReturnsCreatedWithoutContent() throws Exception {
        var request = new ForwardAiMessageRequest(partnerId, "ai-1", null, "cid-1");
        when(chatService.forwardAiMessage(accountId, request)).thenReturn(ForwardChatMessageResult.created(null));

        mockMvc.perform(post("/api/chat/forwards")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"advisorId":"%s","sourceAiMessageId":"ai-1","clientMessageId":"cid-1"}
                                """.formatted(partnerId)))
                .andExpect(status().isCreated())
                .andExpect(content().string(""))
                .andExpect(header().doesNotExist("Content-Type"));
    }
}

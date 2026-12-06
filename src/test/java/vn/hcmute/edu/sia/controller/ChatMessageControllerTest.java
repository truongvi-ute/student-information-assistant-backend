package vn.hcmute.edu.sia.controller;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.internal.ForwardChatMessageResult;
import vn.hcmute.edu.sia.dto.request.ForwardAiMessageRequest;
import vn.hcmute.edu.sia.dto.response.ChatMessageResponse;
import vn.hcmute.edu.sia.dto.response.ForwardedAiContextResponse;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.security.AccountPrincipal;
import vn.hcmute.edu.sia.service.ChatService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ChatMessageControllerTest {

    @Mock private ChatService chatService;
    @InjectMocks private ChatMessageController controller;

    private UUID accountId;
    private AccountPrincipal principal;

    @BeforeEach
    void setUp() {
        accountId = UUID.randomUUID();
        Account account = mock(Account.class);
        when(account.getId()).thenReturn(accountId);
        when(account.getEmail()).thenReturn("student@hcmute.edu.vn");
        when(account.getPasswordHash()).thenReturn("hash");
        when(account.getRole()).thenReturn(AccountRole.STUDENT);
        when(account.isPasswordChangeRequired()).thenReturn(false);
        principal = new AccountPrincipal(account);
    }

    @Test
    @DisplayName("DELETE /api/chat/messages/{id}/for-me gọi hideMessageForMe khi đã xác thực")
    void hideMessageForMe_Authenticated_DelegatesToService() {
        controller.hideMessageForMe(principal, "msg-1");
        verify(chatService).hideMessageForMe(accountId, "msg-1");
    }

    @Test
    @DisplayName("DELETE /api/chat/messages/{id}/for-me từ chối 401 khi thiếu principal")
    void hideMessageForMe_Unauthenticated_ThrowsUnauthorized() {
        assertThatThrownBy(() -> controller.hideMessageForMe(null, "msg-1"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("POST /api/chat/messages/{id}/recall gọi recallMessage khi đã xác thực")
    void recallMessage_Authenticated_DelegatesToService() {
        controller.recallMessage(principal, "msg-2");
        verify(chatService).recallMessage(accountId, "msg-2");
    }

    @Test
    @DisplayName("POST /api/chat/messages/{id}/recall từ chối 401 khi thiếu principal")
    void recallMessage_Unauthenticated_ThrowsUnauthorized() {
        assertThatThrownBy(() -> controller.recallMessage(null, "msg-2"))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    @DisplayName("POST /api/chat/forwards trả 201 khi tạo mới và 200 khi retry cùng clientMessageId")
    void forwardAiMessage_CreatedAndReplayed_ReturnsExpectedStatus() {
        UUID advisorId = UUID.randomUUID();
        ForwardAiMessageRequest request = new ForwardAiMessageRequest(advisorId, "ai-1", "Ghi chú", "cid-1");
        ChatMessageResponse payload = new ChatMessageResponse(
                "msg-fwd-1",
                "conv-1",
                "cid-1",
                accountId.toString(),
                advisorId.toString(),
                "Ghi chú",
                "FORWARDED_AI",
                new ForwardedAiContextResponse("ai-conv-1", "q-1", "ai-1", "Hỏi", "Đáp"),
                Instant.now()
        );

        when(chatService.forwardAiMessage(accountId, request))
                .thenReturn(ForwardChatMessageResult.created(payload))
                .thenReturn(ForwardChatMessageResult.replayed(payload));

        ResponseEntity<ChatMessageResponse> createdRes = controller.forwardAiMessage(principal, request);
        assertThat(createdRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(createdRes.getBody()).isEqualTo(payload);

        ResponseEntity<ChatMessageResponse> replayedRes = controller.forwardAiMessage(principal, request);
        assertThat(replayedRes.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replayedRes.getBody()).isEqualTo(payload);
    }

    @Test
    @DisplayName("POST /api/chat/forwards từ chối 401 khi thiếu principal")
    void forwardAiMessage_Unauthenticated_ThrowsUnauthorized() {
        ForwardAiMessageRequest request = new ForwardAiMessageRequest(UUID.randomUUID(), "ai-1", null, "cid-1");
        assertThatThrownBy(() -> controller.forwardAiMessage(null, request))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }
}

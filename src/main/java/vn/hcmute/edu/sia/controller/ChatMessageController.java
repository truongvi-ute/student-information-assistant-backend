package vn.hcmute.edu.sia.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.internal.ForwardChatMessageResult;
import vn.hcmute.edu.sia.dto.request.ForwardAiMessageRequest;
import vn.hcmute.edu.sia.dto.response.ChatMessageResponse;
import vn.hcmute.edu.sia.security.AccountPrincipal;
import vn.hcmute.edu.sia.service.ChatService;

@RestController
@RequestMapping("/api/chat")
@RequiredArgsConstructor
public class ChatMessageController {

    private final ChatService chatService;

    @DeleteMapping("/messages/{messageId}/for-me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hideMessageForMe(
            @AuthenticationPrincipal AccountPrincipal currentUser,
            @PathVariable String messageId
    ) {
        chatService.hideMessageForMe(requireAuthenticatedAccountId(currentUser), messageId);
    }

    @PostMapping("/messages/{messageId}/recall")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void recallMessage(
            @AuthenticationPrincipal AccountPrincipal currentUser,
            @PathVariable String messageId
    ) {
        chatService.recallMessage(requireAuthenticatedAccountId(currentUser), messageId);
    }

    @PostMapping("/forwards")
    public ResponseEntity<ChatMessageResponse> forwardAiMessage(
            @AuthenticationPrincipal AccountPrincipal currentUser,
            @Valid @RequestBody ForwardAiMessageRequest request
    ) {
        ForwardChatMessageResult result = chatService.forwardAiMessage(
                requireAuthenticatedAccountId(currentUser),
                request
        );
        HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(result.message());
    }

    private static java.util.UUID requireAuthenticatedAccountId(AccountPrincipal currentUser) {
        if (currentUser == null || currentUser.getAccountId() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not authenticated");
        }
        return currentUser.getAccountId();
    }
}

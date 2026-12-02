package vn.hcmute.edu.sia.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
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

    private static java.util.UUID requireAuthenticatedAccountId(AccountPrincipal currentUser) {
        if (currentUser == null || currentUser.getAccountId() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not authenticated");
        }
        return currentUser.getAccountId();
    }
}

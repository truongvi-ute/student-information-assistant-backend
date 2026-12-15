package vn.hcmute.edu.sia.service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import vn.hcmute.edu.sia.dto.internal.ForwardChatMessageResult;
import vn.hcmute.edu.sia.dto.request.ForwardAiMessageRequest;
import vn.hcmute.edu.sia.dto.request.MarkChatReadRequest;
import vn.hcmute.edu.sia.dto.request.SendChatMessageRequest;
import vn.hcmute.edu.sia.dto.response.ChatContactResponse;
import vn.hcmute.edu.sia.dto.response.ChatConversationResponse;
import vn.hcmute.edu.sia.dto.response.ChatHistoryResponse;
import vn.hcmute.edu.sia.dto.response.ClearConversationResponse;
import vn.hcmute.edu.sia.dto.response.DepartmentResponse;
import vn.hcmute.edu.sia.dto.response.MarkChatReadResponse;

public interface ChatService {
    void sendPrivateMessage(UUID senderId, SendChatMessageRequest request);

    List<ChatContactResponse> getContacts(UUID currentUserId);

    ChatHistoryResponse getHistory(UUID currentUserId, UUID contactId, int page, int size);

    boolean hasVisibleConversation(UUID studentId, UUID advisorId);

    List<ChatConversationResponse> getConversations(UUID currentUserId);

    ClearConversationResponse clearConversation(UUID actorId, String conversationId, Instant expectedClearedAt);

    MarkChatReadResponse markConversationAsRead(UUID currentUserId, MarkChatReadRequest request);

    void hideMessageForMe(UUID actorId, String messageId);

    void recallMessage(UUID actorId, String messageId);

    ForwardChatMessageResult forwardAiMessage(UUID studentId, ForwardAiMessageRequest request);

    List<DepartmentResponse> getDepartments();
}

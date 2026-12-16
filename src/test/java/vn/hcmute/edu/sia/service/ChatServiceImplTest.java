package vn.hcmute.edu.sia.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.bson.Document;
import com.mongodb.client.result.UpdateResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationResults;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.internal.ForwardChatMessageResult;
import vn.hcmute.edu.sia.dto.request.ForwardAiMessageRequest;
import vn.hcmute.edu.sia.dto.request.MarkChatReadRequest;
import vn.hcmute.edu.sia.dto.request.SendChatMessageRequest;
import vn.hcmute.edu.sia.dto.response.ChatConversationResponse;
import vn.hcmute.edu.sia.dto.response.ChatHistoryResponse;
import vn.hcmute.edu.sia.dto.response.ChatMessageChangeEvent;
import vn.hcmute.edu.sia.dto.response.ChatMessageEvent;
import vn.hcmute.edu.sia.dto.response.ChatReadReceiptEvent;
import vn.hcmute.edu.sia.dto.response.MarkChatReadResponse;
import vn.hcmute.edu.sia.entity.AIConversation;
import vn.hcmute.edu.sia.entity.AIMessage;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.AdvisorProfile;
import vn.hcmute.edu.sia.entity.ChatMessage;
import vn.hcmute.edu.sia.entity.Department;
import vn.hcmute.edu.sia.entity.DirectConversation;
import vn.hcmute.edu.sia.entity.UserMessage;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.CatalogStatus;
import vn.hcmute.edu.sia.enums.MessageSenderType;
import vn.hcmute.edu.sia.exception.RecallWindowExpiredException;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.AdvisorProfileRepository;
import vn.hcmute.edu.sia.repository.ChatConversationRepository;
import vn.hcmute.edu.sia.repository.ChatMessageRepository;
import vn.hcmute.edu.sia.repository.DepartmentRepository;
import vn.hcmute.edu.sia.service.implement.ChatServiceImpl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ChatServiceImplTest {

    @Mock private AccountRepository accountRepository;
    @Mock private AdvisorProfileRepository advisorProfileRepository;
    @Mock private DepartmentRepository departmentRepository;
    @Mock private SimpMessagingTemplate messagingTemplate;
    @Mock private ChatConversationRepository conversationRepository;
    @Mock private ChatMessageRepository messageRepository;
    @Mock private MongoTemplate mongoTemplate;

    @InjectMocks private ChatServiceImpl chatService;

    @Mock private Account student;
    @Mock private Account advisor;
    @Mock private Account admin;

    private UUID studentId;
    private UUID advisorId;
    private UUID adminId;

    @BeforeEach
    void setUp() {
        studentId = UUID.randomUUID();
        advisorId = UUID.randomUUID();
        adminId = UUID.randomUUID();
        lenient().when(advisorProfileRepository.existsByAccount_IdAndDepartment_Status(advisorId, CatalogStatus.ACTIVE))
                .thenReturn(true);
    }

    @Test
    @DisplayName("Gửi tin nhắn riêng giữa Student và Advisor tạo DirectConversation, lưu UserMessage và gửi STOMP")
    void sendPrivateMessage_StudentToAdvisor_Success() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(student.getId()).thenReturn(studentId);
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getEmail()).thenReturn("student@hcmute.edu.vn");
        when(advisor.getId()).thenReturn(advisorId);
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);
        when(advisor.getEmail()).thenReturn("advisor@hcmute.edu.vn");

        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        )).thenReturn(Optional.empty());
        DirectConversation created = new DirectConversation(studentId, advisorId);
        when(conversationRepository.insert(any(DirectConversation.class))).thenReturn(created);
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), eq(DirectConversation.class)))
                .thenReturn(created);
        when(messageRepository.save(any(UserMessage.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        SendChatMessageRequest request = new SendChatMessageRequest(advisorId, "  Thầy ơi cho em hỏi lịch học  ");
        chatService.sendPrivateMessage(studentId, request);

        ArgumentCaptor<UserMessage> msgCaptor = ArgumentCaptor.forClass(UserMessage.class);
        verify(messageRepository).save(msgCaptor.capture());
        UserMessage savedMsg = msgCaptor.getValue();

        assertThat(savedMsg.getSenderUserId()).isEqualTo(studentId.toString());
        assertThat(savedMsg.getSenderType()).isEqualTo(MessageSenderType.STUDENT);
        assertThat(savedMsg.getContent()).isEqualTo("Thầy ơi cho em hỏi lịch học");

        verify(mongoTemplate).findAndModify(any(Query.class), any(Update.class), eq(DirectConversation.class));
        verify(messagingTemplate).convertAndSendToUser(eq("advisor@hcmute.edu.vn"), eq("/queue/messages"), any(ChatMessageEvent.class));
        verify(messagingTemplate).convertAndSendToUser(eq("student@hcmute.edu.vn"), eq("/queue/messages"), any(ChatMessageEvent.class));
    }

    @Test
    void sendPrivateMessage_ClearedWhileSaving_DoesNotBroadcastOldMessageToRecipient() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(student.getId()).thenReturn(studentId);
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getEmail()).thenReturn("student@hcmute.edu.vn");
        when(advisor.getId()).thenReturn(advisorId);
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);
        var original = new DirectConversation(studentId, advisorId);
        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        )).thenReturn(Optional.of(original));
        var latest = new DirectConversation(studentId, advisorId);
        ReflectionTestUtils.setField(latest, "id", original.getId());
        when(messageRepository.save(any(UserMessage.class))).thenAnswer(inv -> {
            UserMessage saved = inv.getArgument(0);
            ReflectionTestUtils.setField(latest, "advisorClearedAt", saved.getCreatedAt());
            return saved;
        });
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), eq(DirectConversation.class)))
                .thenReturn(latest);

        chatService.sendPrivateMessage(studentId, new SendChatMessageRequest(advisorId, "Tin cùng mốc xóa"));

        verify(messagingTemplate).convertAndSendToUser(eq("student@hcmute.edu.vn"), eq("/queue/messages"), any(ChatMessageEvent.class));
        verifyNoMoreInteractions(messagingTemplate);
    }

    @Test
    @DisplayName("Gửi tin nhắn xử lý DuplicateKeyException khi tạo DirectConversation đồng thời")
    void sendPrivateMessage_DuplicateKeyOnCreate_LoadsExistingConversation() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(student.getId()).thenReturn(studentId);
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getEmail()).thenReturn("student@hcmute.edu.vn");
        when(advisor.getId()).thenReturn(advisorId);
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);
        when(advisor.getEmail()).thenReturn("advisor@hcmute.edu.vn");

        DirectConversation existing = new DirectConversation(studentId, advisorId);
        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        ))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(existing));

        when(conversationRepository.insert(any(DirectConversation.class)))
                .thenThrow(new DuplicateKeyException("Duplicate pair"));
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), eq(DirectConversation.class)))
                .thenReturn(existing);
        when(messageRepository.save(any(UserMessage.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        chatService.sendPrivateMessage(studentId, new SendChatMessageRequest(advisorId, "Xin chào"));

        verify(messageRepository).save(any(UserMessage.class));
    }

    @Test
    @DisplayName("Từ chối gửi tin nhắn nếu không phải cặp Student - Advisor")
    void sendPrivateMessage_InvalidRolePair_ThrowsException() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(adminId)).thenReturn(Optional.of(admin));
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(admin.getRole()).thenReturn(AccountRole.ADMIN);

        assertThatThrownBy(() -> chatService.sendPrivateMessage(
                studentId, new SendChatMessageRequest(adminId, "Hello")
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Chat is only allowed between advisor and student");
    }

    @Test
    @DisplayName("Lấy danh sách DirectConversation cho Student kèm thông tin khoa của Advisor")
    void getConversations_Student_Success() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(student.getRole()).thenReturn(AccountRole.STUDENT);

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        when(conversationRepository.findByStudentIdAndConversationType(studentId.toString(), "ADVISOR"))
                .thenReturn(List.of(conv));

        when(advisor.getId()).thenReturn(advisorId);
        when(advisor.getFullName()).thenReturn("TS. Nguyễn Văn A");
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);
        when(accountRepository.findAllById(any())).thenReturn(List.of(advisor));

        Department dept = new Department("Khoa CNTT");
        AdvisorProfile profile = mock(AdvisorProfile.class);
        when(profile.getAccount()).thenReturn(advisor);
        when(profile.getDepartment()).thenReturn(dept);
        when(advisorProfileRepository.findAllWithAccountAndDepartmentByAccountIdIn(any(), eq(AccountRole.ADVISOR)))
                .thenReturn(List.of(profile));

        Instant latestAt = Instant.parse("2026-12-01T08:00:00Z");
        AggregationResults<Document> previewAgg = new AggregationResults<>(
                List.of(new Document("_id", conv.getId())
                        .append("content", "Em xem quy chế nhé")
                        .append("createdAt", Date.from(latestAt))),
                new Document()
        );
        when(mongoTemplate.aggregate(any(Aggregation.class), eq("messages"), eq(Document.class)))
                .thenReturn(new AggregationResults<>(List.of(), new Document()))
                .thenReturn(previewAgg);

        List<ChatConversationResponse> responses = chatService.getConversations(studentId);

        assertThat(responses).hasSize(1);
        assertThat(responses.getFirst().partnerId()).isEqualTo(advisorId);
        assertThat(responses.getFirst().partnerName()).isEqualTo("TS. Nguyễn Văn A");
        assertThat(responses.getFirst().partnerDepartment()).isEqualTo("Khoa CNTT");
        assertThat(responses.getFirst().lastMessage()).isEqualTo("Em xem quy chế nhé");
        assertThat(responses.getFirst().lastMessageAt()).isEqualTo(latestAt);
    }

    @Test
    @DisplayName("Lấy lịch sử Direct Chat lọc trước phân trang và đảo ngược về thứ tự thời gian tăng dần")
    void getHistory_StudentAndAdvisor_ReturnsChronologicalOrder() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        )).thenReturn(Optional.of(conv));

        UserMessage olderMsg = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Tin nhắn 1");
        UserMessage newerMsg = new UserMessage(conv.getId(), advisorId, AccountRole.ADVISOR, "Tin nhắn 2");
        List<ChatMessage> sliceContentDesc = List.of(newerMsg, olderMsg);

        when(mongoTemplate.find(any(Query.class), eq(ChatMessage.class)))
                .thenReturn(sliceContentDesc);

        ChatHistoryResponse history = chatService.getHistory(studentId, advisorId, 0, 30);

        assertThat(history.conversationId()).isEqualTo(conv.getId());
        assertThat(history.hasNext()).isFalse();
        assertThat(history.messages()).hasSize(2);
        assertThat(history.messages().get(0).conversationId()).isEqualTo(conv.getId());
        assertThat(history.messages().get(0).message()).isEqualTo("Tin nhắn 1");
        assertThat(history.messages().get(0).messageType()).isEqualTo("TEXT");
        assertThat(history.messages().get(0).senderId()).isEqualTo(studentId.toString());
        assertThat(history.messages().get(0).recipientId()).isEqualTo(advisorId.toString());
        assertThat(history.messages().get(1).message()).isEqualTo("Tin nhắn 2");
        assertThat(history.messages().get(1).senderId()).isEqualTo(advisorId.toString());
        assertThat(history.messages().get(1).recipientId()).isEqualTo(studentId.toString());
    }

    @Test
    @DisplayName("Gửi lại tin nhắn trùng clientMessageId không lưu bản ghi mới và chỉ xác nhận lại cho người gửi")
    void sendPrivateMessage_DuplicateClientMessageIdPreCheck_AcksOnlySender() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(student.getId()).thenReturn(studentId);
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getEmail()).thenReturn("student@hcmute.edu.vn");
        when(advisor.getId()).thenReturn(advisorId);
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        )).thenReturn(Optional.of(conv));

        UserMessage existing = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Tin cũ", "client-uuid-1");
        when(mongoTemplate.findOne(any(Query.class), eq(UserMessage.class))).thenReturn(existing);
        ReflectionTestUtils.setField(conv, "lastMessageAt", existing.getCreatedAt());
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), eq(DirectConversation.class)))
                .thenReturn(conv);

        chatService.sendPrivateMessage(studentId, new SendChatMessageRequest(advisorId, "Tin cũ", "  client-uuid-1  "));

        verify(messageRepository, never()).save(any());
        ArgumentCaptor<Update> updateCaptor = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate).findAndModify(any(Query.class), updateCaptor.capture(), eq(DirectConversation.class));
        assertThat(updateCaptor.getValue().getUpdateObject().get("$max", Document.class))
                .containsEntry("last_message_at", existing.getCreatedAt());

        ArgumentCaptor<ChatMessageEvent> eventCaptor = ArgumentCaptor.forClass(ChatMessageEvent.class);
        verify(messagingTemplate).convertAndSendToUser(eq("student@hcmute.edu.vn"), eq("/queue/messages"), eventCaptor.capture());
        verify(messagingTemplate, never()).convertAndSendToUser(eq("advisor@hcmute.edu.vn"), anyString(), any());

        assertThat(eventCaptor.getValue().type()).isEqualTo("CHAT");
        assertThat(eventCaptor.getValue().messageId()).isEqualTo(existing.getId());
        assertThat(eventCaptor.getValue().clientMessageId()).isEqualTo("client-uuid-1");
        assertThat(eventCaptor.getValue().conversationId()).isEqualTo(conv.getId());
    }

    @Test
    @DisplayName("Đua ghi song song trùng clientMessageId gặp DuplicateKeyException chỉ xác nhận lại cho người gửi")
    void sendPrivateMessage_ConcurrentDuplicateKey_AcksOnlySender() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(student.getId()).thenReturn(studentId);
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getEmail()).thenReturn("student@hcmute.edu.vn");
        when(advisor.getId()).thenReturn(advisorId);
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        )).thenReturn(Optional.of(conv));

        UserMessage existing = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Tin song song", "client-race-1");
        when(mongoTemplate.findOne(any(Query.class), eq(UserMessage.class)))
                .thenReturn(null)
                .thenReturn(existing);
        when(messageRepository.save(any(UserMessage.class)))
                .thenThrow(new DuplicateKeyException("uq_direct_msg_client_id"));
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), eq(DirectConversation.class)))
                .thenReturn(conv);

        chatService.sendPrivateMessage(studentId, new SendChatMessageRequest(advisorId, "Tin song song", "client-race-1"));

        verify(mongoTemplate).findAndModify(any(Query.class), any(Update.class), eq(DirectConversation.class));
        verify(messagingTemplate).convertAndSendToUser(eq("student@hcmute.edu.vn"), eq("/queue/messages"), any(ChatMessageEvent.class));
        verify(messagingTemplate, never()).convertAndSendToUser(eq("advisor@hcmute.edu.vn"), anyString(), any());
    }

    @Test
    @DisplayName("Đánh dấu đã đọc dùng findAndModify $max theo createdAt và phát ChatReadReceiptEvent tới cả 2 phía")
    void markConversationAsRead_ByLastMessageId_UpdatesMaxAndBroadcastsToBoth() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(student.getId()).thenReturn(studentId);
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getEmail()).thenReturn("student@hcmute.edu.vn");
        when(advisor.getId()).thenReturn(advisorId);
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);
        when(advisor.getEmail()).thenReturn("advisor@hcmute.edu.vn");

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        )).thenReturn(Optional.of(conv));

        Instant displayedCreatedAt = Instant.parse("2026-11-24T10:15:30Z");
        UserMessage displayedMsg = new UserMessage(conv.getId(), advisorId, AccountRole.ADVISOR, "Thầy đã xem hồ sơ");
        ReflectionTestUtils.setField(displayedMsg, "createdAt", displayedCreatedAt);

        when(messageRepository.findById(displayedMsg.getId())).thenReturn(Optional.of(displayedMsg));
        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(DirectConversation.class)
        )).thenReturn(conv);

        MarkChatReadResponse response = chatService.markConversationAsRead(
                studentId,
                new MarkChatReadRequest(advisorId, displayedMsg.getId(), null)
        );

        assertThat(response.updated()).isTrue();
        assertThat(response.conversationId()).isEqualTo(conv.getId());
        assertThat(response.lastReadAt()).isEqualTo(displayedCreatedAt);

        ArgumentCaptor<Update> updateCaptor = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate).findAndModify(
                any(Query.class),
                updateCaptor.capture(),
                any(FindAndModifyOptions.class),
                eq(DirectConversation.class)
        );
        Document updateDoc = updateCaptor.getValue().getUpdateObject();
        assertThat(updateDoc.get("$max", Document.class).get("student_last_read_at")).isEqualTo(displayedCreatedAt);

        ArgumentCaptor<ChatReadReceiptEvent> receiptCaptor = ArgumentCaptor.forClass(ChatReadReceiptEvent.class);
        verify(messagingTemplate).convertAndSendToUser(eq("advisor@hcmute.edu.vn"), eq("/queue/read-receipts"), receiptCaptor.capture());
        verify(messagingTemplate).convertAndSendToUser(eq("student@hcmute.edu.vn"), eq("/queue/read-receipts"), any(ChatReadReceiptEvent.class));

        assertThat(receiptCaptor.getValue().type()).isEqualTo("READ_RECEIPT");
        assertThat(receiptCaptor.getValue().readerId()).isEqualTo(studentId.toString());
        assertThat(receiptCaptor.getValue().lastReadAt()).isEqualTo(displayedCreatedAt);
    }

    @Test
    @DisplayName("Đánh dấu đã đọc khi tab khác vừa nâng mốc mới hơn trả đúng mốc DB và không phát lặp READ_RECEIPT")
    void markConversationAsRead_ConcurrentNewerWatermark_ReturnsActualDbWatermark() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);

        Instant initialReadAt = Instant.parse("2026-11-24T10:00:00Z");
        Instant tabAReadAt = Instant.parse("2026-11-24T10:10:00Z");
        Instant tabBTargetReadAt = Instant.parse("2026-11-24T10:05:00Z");

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        ReflectionTestUtils.setField(conv, "lastMessageAt", tabAReadAt);
        ReflectionTestUtils.setField(conv, "studentLastReadAt", initialReadAt);

        DirectConversation stateJustBeforeUpdate = new DirectConversation(studentId, advisorId);
        ReflectionTestUtils.setField(stateJustBeforeUpdate, "lastMessageAt", tabAReadAt);
        ReflectionTestUtils.setField(stateJustBeforeUpdate, "studentLastReadAt", tabAReadAt);

        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        )).thenReturn(Optional.of(conv));
        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(DirectConversation.class)
        )).thenReturn(stateJustBeforeUpdate);

        MarkChatReadResponse response = chatService.markConversationAsRead(
                studentId,
                new MarkChatReadRequest(advisorId, null, tabBTargetReadAt)
        );

        assertThat(response.updated()).isFalse();
        assertThat(response.lastReadAt()).isEqualTo(tabAReadAt);
        verifyNoInteractions(messagingTemplate);
    }

    @Test
    @DisplayName("Từ chối đánh dấu đã đọc nếu lastMessageId thuộc hội thoại khác")
    void markConversationAsRead_MessageFromOtherConversation_ThrowsBadRequest() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        )).thenReturn(Optional.of(conv));

        UserMessage foreignMsg = new UserMessage("other-conv", advisorId, AccountRole.ADVISOR, "Tin khác");
        when(messageRepository.findById(foreignMsg.getId())).thenReturn(Optional.of(foreignMsg));

        assertThatThrownBy(() -> chatService.markConversationAsRead(
                studentId,
                new MarkChatReadRequest(advisorId, foreignMsg.getId(), null)
        ))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("does not belong to this conversation");
    }

    @Test
    @DisplayName("getConversations tính unreadCount từ aggregation theo mốc đọc và trả kèm partnerLastReadAt")
    void getConversations_ComputesUnreadCountAndPartnerLastReadAt() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(student.getRole()).thenReturn(AccountRole.STUDENT);

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        Instant partnerReadAt = Instant.parse("2026-11-24T09:00:00Z");
        Instant msgAt = Instant.parse("2026-11-24T10:00:00Z");
        ReflectionTestUtils.setField(conv, "lastMessage", "Em kiểm tra lại lịch thi nhé");
        ReflectionTestUtils.setField(conv, "lastMessageAt", msgAt);
        ReflectionTestUtils.setField(conv, "advisorLastReadAt", partnerReadAt);

        when(conversationRepository.findByStudentIdAndConversationType(studentId.toString(), "ADVISOR"))
                .thenReturn(List.of(conv));

        when(advisor.getId()).thenReturn(advisorId);
        when(advisor.getFullName()).thenReturn("TS. Nguyễn Văn A");
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);
        when(accountRepository.findAllById(any())).thenReturn(List.of(advisor));
        when(advisorProfileRepository.findAllWithAccountAndDepartmentByAccountIdIn(any(), eq(AccountRole.ADVISOR)))
                .thenReturn(List.of());

        AggregationResults<Document> aggResults = new AggregationResults<>(
                List.of(new Document("_id", conv.getId()).append("unreadCount", 3L)),
                new Document()
        );
        when(mongoTemplate.aggregate(any(Aggregation.class), eq("messages"), eq(Document.class)))
                .thenReturn(aggResults);

        List<ChatConversationResponse> responses = chatService.getConversations(studentId);

        assertThat(responses).hasSize(1);
        assertThat(responses.getFirst().unreadCount()).isEqualTo(3L);
        assertThat(responses.getFirst().partnerLastReadAt()).isEqualTo(partnerReadAt);
    }

    @Test
    @DisplayName("Xóa phía tôi cập nhật sender_hidden_at và chỉ phát MESSAGE_HIDDEN tới người gửi")
    void hideMessageForMe_Owner_UpdatesAndEmitsOnlyToActor() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);
        when(student.getEmail()).thenReturn("student@hcmute.edu.vn");

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        UserMessage msg = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Tin cần ẩn");

        when(messageRepository.findById(msg.getId())).thenReturn(Optional.of(msg));
        when(conversationRepository.findById(conv.getId())).thenReturn(Optional.of(conv));
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(UserMessage.class)))
                .thenReturn(UpdateResult.acknowledged(1L, 1L, null));

        chatService.hideMessageForMe(studentId, msg.getId());

        ArgumentCaptor<ChatMessageChangeEvent> eventCaptor = ArgumentCaptor.forClass(ChatMessageChangeEvent.class);
        verify(messagingTemplate).convertAndSendToUser(
                eq("student@hcmute.edu.vn"),
                eq("/queue/message-changes"),
                eventCaptor.capture()
        );
        verify(messagingTemplate, never()).convertAndSendToUser(eq("advisor@hcmute.edu.vn"), anyString(), any());

        ChatMessageChangeEvent event = eventCaptor.getValue();
        assertThat(event.eventType()).isEqualTo("MESSAGE_HIDDEN");
        assertThat(event.messageId()).isEqualTo(msg.getId());
        assertThat(event.conversationId()).isEqualTo(conv.getId());
        assertThat(event.actorId()).isEqualTo(studentId.toString());
        assertThat(event.partnerId()).isEqualTo(advisorId.toString());
    }

    @Test
    @DisplayName("Xóa phía tôi bị từ chối 403 nếu không phải tác giả hoặc 404 nếu người ngoài")
    void hideMessageForMe_WrongActor_ThrowsForbiddenOrNotFound() {
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);
        when(advisor.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        UserMessage studentMsg = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Tin của SV");
        when(messageRepository.findById(studentMsg.getId())).thenReturn(Optional.of(studentMsg));
        when(conversationRepository.findById(conv.getId())).thenReturn(Optional.of(conv));

        assertThatThrownBy(() -> chatService.hideMessageForMe(advisorId, studentMsg.getId()))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("You can only delete messages you sent");

        UUID outsiderId = UUID.randomUUID();
        Account outsider = mock(Account.class);
        when(accountRepository.findById(outsiderId)).thenReturn(Optional.of(outsider));
        when(outsider.getRole()).thenReturn(AccountRole.STUDENT);
        when(outsider.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);

        assertThatThrownBy(() -> chatService.hideMessageForMe(outsiderId, studentMsg.getId()))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Message not found");
    }

    @Test
    @DisplayName("Xóa phía tôi lặp lại (idempotent) không cập nhật và không phát thêm sự kiện")
    void hideMessageForMe_AlreadyHidden_IdempotentNoEvent() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        UserMessage msg = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Tin đã ẩn");
        ReflectionTestUtils.setField(msg, "senderHiddenAt", Instant.now());

        when(messageRepository.findById(msg.getId())).thenReturn(Optional.of(msg));
        when(conversationRepository.findById(conv.getId())).thenReturn(Optional.of(conv));

        chatService.hideMessageForMe(studentId, msg.getId());

        verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq(UserMessage.class));
        verifyNoInteractions(messagingTemplate);
    }

    @Test
    @DisplayName("Retry gửi lại tin đã ẩn phía tôi không phát lại CHAT về người gửi")
    void sendPrivateMessage_RetryAlreadyHiddenBySender_DoesNotResendToSender() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(student.getId()).thenReturn(studentId);
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(advisor.getId()).thenReturn(advisorId);
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        ReflectionTestUtils.setField(conv, "lastMessageAt", Instant.now());
        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        )).thenReturn(Optional.of(conv));

        UserMessage hiddenExisting = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Tin đã ẩn", "retry-hidden-1");
        ReflectionTestUtils.setField(hiddenExisting, "senderHiddenAt", Instant.now());
        when(mongoTemplate.findOne(any(Query.class), eq(UserMessage.class))).thenReturn(hiddenExisting);
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), eq(DirectConversation.class)))
                .thenReturn(conv);

        chatService.sendPrivateMessage(studentId, new SendChatMessageRequest(advisorId, "Tin đã ẩn", "retry-hidden-1"));

        verify(messagingTemplate, never()).convertAndSendToUser(eq("student@hcmute.edu.vn"), anyString(), any());
    }

    @Test
    @DisplayName("Thu hồi trong 120.000 giây xóa nội dung/ngữ cảnh và phát MESSAGE_RECALLED cho cả hai phía")
    void recallMessage_AtExact120Seconds_UpdatesMessageAndNotifiesBothParties() {
        Instant createdAt = Instant.parse("2026-12-03T10:00:00.000Z");
        Instant now = createdAt.plusSeconds(120);
        ChatServiceImpl fixedService = chatServiceAt(now);

        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);
        when(student.getEmail()).thenReturn("student@hcmute.edu.vn");
        when(advisor.getEmail()).thenReturn("advisor@hcmute.edu.vn");

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        UserMessage msg = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Tin cần thu hồi");
        ReflectionTestUtils.setField(msg, "createdAt", createdAt);

        when(messageRepository.findById(msg.getId())).thenReturn(Optional.of(msg));
        when(conversationRepository.findById(conv.getId())).thenReturn(Optional.of(conv));
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(UserMessage.class)))
                .thenReturn(UpdateResult.acknowledged(1L, 1L, null));

        fixedService.recallMessage(studentId, msg.getId());

        ArgumentCaptor<Update> updateCaptor = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate).updateFirst(any(Query.class), updateCaptor.capture(), eq(UserMessage.class));
        Document updateDoc = updateCaptor.getValue().getUpdateObject();
        assertThat(updateDoc.get("$set", Document.class).getString("content")).isEmpty();
        assertThat(updateDoc.get("$unset", Document.class)).containsKey("forwarded_context");

        ArgumentCaptor<ChatMessageChangeEvent> eventCaptor = ArgumentCaptor.forClass(ChatMessageChangeEvent.class);
        verify(messagingTemplate).convertAndSendToUser(
                eq("student@hcmute.edu.vn"),
                eq("/queue/message-changes"),
                eventCaptor.capture()
        );
        verify(messagingTemplate).convertAndSendToUser(
                eq("advisor@hcmute.edu.vn"),
                eq("/queue/message-changes"),
                eq(eventCaptor.getValue())
        );
        assertThat(eventCaptor.getValue().eventType()).isEqualTo("MESSAGE_RECALLED");
        assertThat(eventCaptor.getValue().messageId()).isEqualTo(msg.getId());
    }

    @Test
    @DisplayName("Thu hồi quá 120 giây (120.001 giây) ném RecallWindowExpiredException với code RECALL_WINDOW_EXPIRED")
    void recallMessage_After120Seconds_ThrowsRecallWindowExpired() {
        Instant createdAt = Instant.parse("2026-12-03T10:00:00.000Z");
        ChatServiceImpl fixedService = chatServiceAt(createdAt.plusSeconds(120).plusMillis(1));

        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        UserMessage msg = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Tin quá hạn");
        ReflectionTestUtils.setField(msg, "createdAt", createdAt);

        when(messageRepository.findById(msg.getId())).thenReturn(Optional.of(msg));
        when(conversationRepository.findById(conv.getId())).thenReturn(Optional.of(conv));

        assertThatThrownBy(() -> fixedService.recallMessage(studentId, msg.getId()))
                .isInstanceOf(RecallWindowExpiredException.class)
                .extracting(ex -> ((RecallWindowExpiredException) ex).getCode())
                .isEqualTo(RecallWindowExpiredException.CODE);

        verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq(UserMessage.class));
        verifyNoInteractions(messagingTemplate);
    }

    @Test
    @DisplayName("Thu hồi bởi người không phải tác giả trả 403; tin đã thu hồi trước đó là idempotent")
    void recallMessage_NonOwnerAndAlreadyRecalled_HandledCorrectly() {
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);
        when(advisor.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        UserMessage msg = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Tin của SV");
        when(messageRepository.findById(msg.getId())).thenReturn(Optional.of(msg));
        when(conversationRepository.findById(conv.getId())).thenReturn(Optional.of(conv));

        assertThatThrownBy(() -> chatService.recallMessage(advisorId, msg.getId()))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN);

        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);
        ReflectionTestUtils.setField(msg, "deletedAt", Instant.now());

        chatService.recallMessage(studentId, msg.getId());
        verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq(UserMessage.class));
        verifyNoInteractions(messagingTemplate);
    }

    @Test
    @DisplayName("Race condition thu hồi: modifiedCount=0 trả im lặng nếu đã deleted, ngược lại báo quá hạn")
    void recallMessage_RaceModifiedZero_ChecksLatestState() {
        Instant createdAt = Instant.parse("2026-12-03T10:00:00.000Z");
        ChatServiceImpl fixedService = chatServiceAt(createdAt.plusSeconds(30));

        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        UserMessage freshMsg = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Race");
        ReflectionTestUtils.setField(freshMsg, "createdAt", createdAt);

        UserMessage deletedCopy = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Race");
        ReflectionTestUtils.setField(deletedCopy, "id", freshMsg.getId());
        ReflectionTestUtils.setField(deletedCopy, "content", "");
        ReflectionTestUtils.setField(deletedCopy, "deletedAt", createdAt.plusSeconds(29));

        when(conversationRepository.findById(conv.getId())).thenReturn(Optional.of(conv));
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(UserMessage.class)))
                .thenReturn(UpdateResult.acknowledged(0L, 0L, null));

        when(messageRepository.findById(freshMsg.getId()))
                .thenReturn(Optional.of(freshMsg))
                .thenReturn(Optional.of(deletedCopy));
        fixedService.recallMessage(studentId, freshMsg.getId());
        verifyNoInteractions(messagingTemplate);

        when(messageRepository.findById(freshMsg.getId())).thenReturn(Optional.of(freshMsg));
        assertThatThrownBy(() -> fixedService.recallMessage(studentId, freshMsg.getId()))
                .isInstanceOf(RecallWindowExpiredException.class);
    }

    @Test
    @DisplayName("Retry gửi lại tin đã thu hồi phát MESSAGE_RECALLED thay vì CHAT")
    void sendPrivateMessage_RetryRecalledMessage_EmitsRecalledNotChat() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(student.getId()).thenReturn(studentId);
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getEmail()).thenReturn("student@hcmute.edu.vn");
        when(advisor.getId()).thenReturn(advisorId);
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);

        DirectConversation conv = new DirectConversation(studentId, advisorId);
        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        )).thenReturn(Optional.of(conv));

        UserMessage recalledExisting = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Tin gốc", "retry-recall-1");
        ReflectionTestUtils.setField(recalledExisting, "content", "");
        ReflectionTestUtils.setField(recalledExisting, "deletedAt", Instant.now());
        when(mongoTemplate.findOne(any(Query.class), eq(UserMessage.class))).thenReturn(recalledExisting);

        chatService.sendPrivateMessage(studentId, new SendChatMessageRequest(advisorId, "Tin gốc", "retry-recall-1"));

        verify(messagingTemplate).convertAndSendToUser(
                eq("student@hcmute.edu.vn"),
                eq("/queue/message-changes"),
                any(ChatMessageChangeEvent.class)
        );
        verify(messagingTemplate, never()).convertAndSendToUser(anyString(), eq("/queue/messages"), any());
    }

    private ChatServiceImpl chatServiceAt(Instant fixedInstant) {
        return new ChatServiceImpl(
                accountRepository,
                advisorProfileRepository,
                departmentRepository,
                messagingTemplate,
                conversationRepository,
                messageRepository,
                mongoTemplate,
                Clock.fixed(fixedInstant, ZoneOffset.UTC)
        );
    }

    @Test
    @DisplayName("Chuyển tiếp cặp hỏi đáp AI tạo bản sao độc lập FORWARDED_AI và phát cho cả hai phía")
    void forwardAiMessage_ValidSource_CreatesSnapshotAndBroadcasts() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(student.getId()).thenReturn(studentId);
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);
        when(student.getEmail()).thenReturn("student@hcmute.edu.vn");
        when(advisor.getId()).thenReturn(advisorId);
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);
        when(advisor.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);
        when(advisor.getEmail()).thenReturn("advisor@hcmute.edu.vn");

        DirectConversation directConv = new DirectConversation(studentId, advisorId);
        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        )).thenReturn(Optional.of(directConv));
        when(mongoTemplate.findOne(any(Query.class), eq(UserMessage.class))).thenReturn(null);

        AIConversation aiConv = new AIConversation(studentId, "Học bổng", null);
        UserMessage question = new UserMessage(aiConv.getId(), studentId, AccountRole.STUDENT, "GPA 3.2 có đạt học bổng?");
        AIMessage aiAnswer = new AIMessage(aiConv.getId(), "Theo quy chế là đạt.", List.of(), null, question.getId());

        when(messageRepository.findById(aiAnswer.getId())).thenReturn(Optional.of(aiAnswer));
        when(conversationRepository.findById(aiConv.getId())).thenReturn(Optional.of(aiConv));
        when(messageRepository.findById(question.getId())).thenReturn(Optional.of(question));
        when(messageRepository.insert(any(UserMessage.class))).thenAnswer(inv -> inv.getArgument(0));
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), eq(DirectConversation.class)))
                .thenReturn(directConv);

        ForwardChatMessageResult result = chatService.forwardAiMessage(
                studentId,
                new ForwardAiMessageRequest(advisorId, aiAnswer.getId(), "Em hỏi thêm về phần này", "cid-fwd-1")
        );

        assertThat(result.created()).isTrue();
        assertThat(result.message().messageType()).isEqualTo("FORWARDED_AI");
        assertThat(result.message().message()).isEqualTo("Em hỏi thêm về phần này");
        assertThat(result.message().forwardedContext()).isNotNull();
        assertThat(result.message().forwardedContext().question()).isEqualTo("GPA 3.2 có đạt học bổng?");
        assertThat(result.message().forwardedContext().answer()).isEqualTo("Theo quy chế là đạt.");

        ArgumentCaptor<ChatMessageEvent> eventCaptor = ArgumentCaptor.forClass(ChatMessageEvent.class);
        verify(messagingTemplate).convertAndSendToUser(
                eq("advisor@hcmute.edu.vn"), eq("/queue/messages"), eventCaptor.capture()
        );
        verify(messagingTemplate).convertAndSendToUser(
                eq("student@hcmute.edu.vn"), eq("/queue/messages"), eq(eventCaptor.getValue())
        );
        assertThat(eventCaptor.getValue().messageType()).isEqualTo("FORWARDED_AI");
        assertThat(eventCaptor.getValue().forwardedContext().sourceAiMessageId()).isEqualTo(aiAnswer.getId());
    }

    @Test
    @DisplayName("Retry forward cùng clientMessageId thành công ngay cả khi nguồn chatbot đã bị xóa, từ chối 409 nếu bản đích đã thu hồi")
    void forwardAiMessage_RetryWithoutSource_ReplaysAndRejectsRecalled() {
        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(student.getId()).thenReturn(studentId);
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);
        when(student.getEmail()).thenReturn("student@hcmute.edu.vn");
        when(advisor.getId()).thenReturn(advisorId);
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);
        when(advisor.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);

        DirectConversation directConv = new DirectConversation(studentId, advisorId);
        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        )).thenReturn(Optional.of(directConv));

        UserMessage existing = UserMessage.forwardedAi(
                directConv.getId(), studentId, null, "ai-conv-deleted", "q-1", "ai-1", "Hỏi?", "Đáp.", "cid-fwd-retry"
        );
        when(mongoTemplate.findOne(any(Query.class), eq(UserMessage.class))).thenReturn(existing);

        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), eq(DirectConversation.class)))
                .thenReturn(directConv);
        ForwardChatMessageResult replayed = chatService.forwardAiMessage(
                studentId,
                new ForwardAiMessageRequest(advisorId, "ai-1", null, "cid-fwd-retry")
        );
        assertThat(replayed.created()).isFalse();
        assertThat(replayed.message().messageId()).isEqualTo(existing.getId());
        verify(messageRepository, never()).findById("ai-1");

        ReflectionTestUtils.setField(existing, "deletedAt", Instant.now());
        assertThatThrownBy(() -> chatService.forwardAiMessage(
                studentId,
                new ForwardAiMessageRequest(advisorId, "ai-1", null, "cid-fwd-retry")
        ))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(org.springframework.http.HttpStatus.CONFLICT);
    }

    @Test
    @DisplayName("Chặn 409 với tin AI cũ thiếu replyToMessageId, 403 với ADVISOR và 404 với hội thoại người khác")
    void forwardAiMessage_ValidationAndAccessGuards() {
        when(accountRepository.findById(advisorId)).thenReturn(Optional.of(advisor));
        when(advisor.getRole()).thenReturn(AccountRole.ADVISOR);
        when(advisor.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);

        assertThatThrownBy(() -> chatService.forwardAiMessage(
                advisorId,
                new ForwardAiMessageRequest(studentId, "ai-1", null, "cid-1")
        ))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN);

        when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        when(student.getRole()).thenReturn(AccountRole.STUDENT);
        when(student.getAccessStatus()).thenReturn(AccountAccessStatus.ACTIVE);
        when(advisor.getId()).thenReturn(advisorId);

        DirectConversation directConv = new DirectConversation(studentId, advisorId);
        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        )).thenReturn(Optional.empty());

        AIConversation ownAiConv = new AIConversation(studentId, "Cũ", null);
        AIMessage legacyAi = new AIMessage(ownAiConv.getId(), "Tin AI cũ không có replyToMessageId", List.of());
        when(messageRepository.findById(legacyAi.getId())).thenReturn(Optional.of(legacyAi));
        when(conversationRepository.findById(ownAiConv.getId())).thenReturn(Optional.of(ownAiConv));

        assertThatThrownBy(() -> chatService.forwardAiMessage(
                studentId,
                new ForwardAiMessageRequest(advisorId, legacyAi.getId(), null, "cid-legacy")
        ))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(org.springframework.http.HttpStatus.CONFLICT);

        verify(conversationRepository, never()).insert(any(DirectConversation.class));

        AIConversation otherAiConv = new AIConversation(UUID.randomUUID(), "Của người khác", null);
        AIMessage otherAi = new AIMessage(otherAiConv.getId(), "Đáp", List.of(), null, "q-other");
        when(messageRepository.findById(otherAi.getId())).thenReturn(Optional.of(otherAi));
        when(conversationRepository.findById(otherAiConv.getId())).thenReturn(Optional.of(otherAiConv));

        assertThatThrownBy(() -> chatService.forwardAiMessage(
                studentId,
                new ForwardAiMessageRequest(advisorId, otherAi.getId(), null, "cid-other")
        ))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(org.springframework.http.HttpStatus.NOT_FOUND);

        when(conversationRepository.findByStudentIdAndAdvisorIdAndConversationType(
                studentId.toString(), advisorId.toString(), "ADVISOR"
        )).thenReturn(Optional.of(directConv));
        UserMessage textCollision = new UserMessage(directConv.getId(), studentId, AccountRole.STUDENT, "Tin TEXT", "cid-conflict");
        when(mongoTemplate.findOne(any(Query.class), eq(UserMessage.class))).thenReturn(textCollision);

        assertThatThrownBy(() -> chatService.forwardAiMessage(
                studentId,
                new ForwardAiMessageRequest(advisorId, otherAi.getId(), null, "cid-conflict")
        ))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(org.springframework.http.HttpStatus.CONFLICT);
    }
}

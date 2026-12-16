package vn.hcmute.edu.sia.service;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.IndexOperations;
import org.springframework.data.mongodb.core.index.IndexResolver;
import org.springframework.data.mongodb.core.index.MongoPersistentEntityIndexResolver;
import org.springframework.data.mongodb.core.mapping.MongoMappingContext;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.support.ExecutorSubscribableChannel;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.request.ForwardAiMessageRequest;
import vn.hcmute.edu.sia.dto.request.MarkChatReadRequest;
import vn.hcmute.edu.sia.dto.request.SendChatMessageRequest;
import vn.hcmute.edu.sia.dto.response.ChatConversationResponse;
import vn.hcmute.edu.sia.dto.response.ChatReadReceiptEvent;
import vn.hcmute.edu.sia.dto.response.MarkChatReadResponse;
import vn.hcmute.edu.sia.entity.AIConversation;
import vn.hcmute.edu.sia.entity.AIMessage;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.ChatConversation;
import vn.hcmute.edu.sia.entity.ChatMessage;
import vn.hcmute.edu.sia.entity.DirectConversation;
import vn.hcmute.edu.sia.entity.UserMessage;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.CatalogStatus;
import vn.hcmute.edu.sia.exception.RecallWindowExpiredException;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.AdvisorProfileRepository;
import vn.hcmute.edu.sia.repository.ChatConversationRepository;
import vn.hcmute.edu.sia.repository.ChatMessageRepository;
import vn.hcmute.edu.sia.repository.DepartmentRepository;
import vn.hcmute.edu.sia.service.implement.ChatServiceImpl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest
class ChatConcurrencyIntegrationTest {

    @Autowired private MongoTemplate mongoTemplate;
    @Autowired private MongoMappingContext mongoMappingContext;
    @Autowired private ChatConversationRepository conversationRepository;
    @Autowired private ChatMessageRepository messageRepository;

    private AccountRepository accountRepository;
    private AdvisorProfileRepository advisorProfileRepository;
    private DepartmentRepository departmentRepository;
    private RecordingSimpMessagingTemplate messagingTemplate;
    private ChatServiceImpl chatService;

    private UUID studentId;
    private UUID advisorId1;
    private UUID advisorId2;
    private Account student;
    private Account advisor1;
    private Account advisor2;

    @BeforeEach
    void setUp() {
        ensureEntityIndexes();

        accountRepository = mock(AccountRepository.class);
        advisorProfileRepository = mock(AdvisorProfileRepository.class);
        departmentRepository = mock(DepartmentRepository.class);
        messagingTemplate = new RecordingSimpMessagingTemplate();

        chatService = new ChatServiceImpl(
                accountRepository,
                advisorProfileRepository,
                departmentRepository,
                messagingTemplate,
                conversationRepository,
                messageRepository,
                mongoTemplate
        );

        studentId = UUID.randomUUID();
        advisorId1 = UUID.randomUUID();
        advisorId2 = UUID.randomUUID();

        student = createAccount(studentId, "Sinh viên Test", "student.int." + studentId + "@hcmute.edu.vn", AccountRole.STUDENT);
        advisor1 = createAccount(advisorId1, "Cố vấn Test 1", "advisor1.int." + advisorId1 + "@hcmute.edu.vn", AccountRole.ADVISOR);
        advisor2 = createAccount(advisorId2, "Cố vấn Test 2", "advisor2.int." + advisorId2 + "@hcmute.edu.vn", AccountRole.ADVISOR);

        lenient().when(accountRepository.findById(studentId)).thenReturn(Optional.of(student));
        lenient().when(accountRepository.findById(advisorId1)).thenReturn(Optional.of(advisor1));
        lenient().when(accountRepository.findById(advisorId2)).thenReturn(Optional.of(advisor2));
        lenient().when(accountRepository.findAllById(any())).thenReturn(List.of(student, advisor1, advisor2));
        lenient().when(advisorProfileRepository.existsByAccount_IdAndDepartment_Status(any(), eq(CatalogStatus.ACTIVE)))
                .thenReturn(true);
        lenient().when(advisorProfileRepository.findAllWithAccountAndDepartmentByAccountIdIn(any(), eq(AccountRole.ADVISOR)))
                .thenReturn(List.of());
    }

    @AfterEach
    void cleanUpMongo() {
        List<DirectConversation> createdDirect = conversationRepository
                .findByStudentIdAndConversationType(studentId.toString(), "ADVISOR");
        if (!createdDirect.isEmpty()) {
            List<String> convIds = createdDirect.stream().map(DirectConversation::getId).toList();
            mongoTemplate.remove(new Query(Criteria.where("conversation_id").in(convIds)), ChatMessage.class);
            mongoTemplate.remove(new Query(Criteria.where("_id").in(convIds)), ChatConversation.class);
        }

        List<AIConversation> createdAi = mongoTemplate.find(
                new Query(Criteria.where("student_id").is(studentId.toString()).and("conversation_type").is("AI")),
                AIConversation.class
        );
        if (!createdAi.isEmpty()) {
            List<String> aiConvIds = createdAi.stream().map(AIConversation::getId).toList();
            mongoTemplate.remove(new Query(Criteria.where("conversation_id").in(aiConvIds)), ChatMessage.class);
            mongoTemplate.remove(new Query(Criteria.where("_id").in(aiConvIds)), ChatConversation.class);
        }
    }

    @Test
    @DisplayName("MongoDB thật: nhiều luồng gửi song song cùng clientMessageId chỉ lưu 1 bản ghi và gửi 1 thông báo tới người nhận")
    void sendPrivateMessage_ConcurrentSameClientMessageId_RealMongoDeduplicates() throws Exception {
        int threads = 6;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        String clientMsgId = "race-" + UUID.randomUUID();

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<?>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    chatService.sendPrivateMessage(
                            studentId,
                            new SendChatMessageRequest(advisorId1, "Tin nhắn đồng thời", clientMsgId)
                    );
                    return null;
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        }

        DirectConversation conv = conversationRepository
                .findByStudentIdAndAdvisorIdAndConversationType(studentId.toString(), advisorId1.toString(), "ADVISOR")
                .orElseThrow();

        long storedCount = mongoTemplate.count(
                new Query(Criteria.where("conversation_id").is(conv.getId())),
                UserMessage.class
        );
        assertThat(storedCount).isEqualTo(1L);

        long advisorReceives = messagingTemplate.sent.stream()
                .filter(s -> s.user().equals(advisor1.getEmail()) && s.destination().equals("/queue/messages"))
                .count();
        long studentAcks = messagingTemplate.sent.stream()
                .filter(s -> s.user().equals(student.getEmail()) && s.destination().equals("/queue/messages"))
                .count();

        assertThat(advisorReceives).isEqualTo(1L);
        assertThat(studentAcks).isEqualTo(threads);
    }

    @Test
    @DisplayName("MongoDB thật: retry sau khi lưu tin thành công tự vá lastMessage, phát bù 1 lần và không lặp ở lần retry sau")
    void sendPrivateMessage_RetryRepairsStaleConversationLastMessageAndDoesNotRepeatAfterHealed() {
        DirectConversation conv = conversationRepository.insert(new DirectConversation(studentId, advisorId1));
        Instant failedEarlierAt = Instant.now().minusSeconds(5).truncatedTo(ChronoUnit.MILLIS);
        UserMessage stored = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Tin bị rớt cập nhật", "retry-heal-1");
        ReflectionTestUtils.setField(stored, "createdAt", failedEarlierAt);
        ReflectionTestUtils.setField(stored, "updatedAt", failedEarlierAt);
        messageRepository.save(stored);

        chatService.sendPrivateMessage(
                studentId,
                new SendChatMessageRequest(advisorId1, "Tin bị rớt cập nhật", "retry-heal-1")
        );

        DirectConversation reloaded = mongoTemplate.findById(conv.getId(), DirectConversation.class);
        assertThat(reloaded).isNotNull();
        assertThat(reloaded.getLastMessage()).isNull();
        assertThat(reloaded.getLastMessageAt()).isEqualTo(failedEarlierAt);

        List<ChatConversationResponse> studentConvs = chatService.getConversations(studentId);
        assertThat(studentConvs).hasSize(1);
        assertThat(studentConvs.getFirst().lastMessage()).isEqualTo("Tin bị rớt cập nhật");

        long msgCount = mongoTemplate.count(new Query(Criteria.where("conversation_id").is(conv.getId())), UserMessage.class);
        assertThat(msgCount).isEqualTo(1L);

        assertThat(messagingTemplate.sent)
                .filteredOn(s -> s.user().equals(advisor1.getEmail()) && s.destination().equals("/queue/messages"))
                .hasSize(1);
        assertThat(messagingTemplate.sent)
                .filteredOn(s -> s.user().equals(student.getEmail()) && s.destination().equals("/queue/messages"))
                .hasSize(1);

        messagingTemplate.sent.clear();

        chatService.sendPrivateMessage(
                studentId,
                new SendChatMessageRequest(advisorId1, "Tin bị rớt cập nhật", "retry-heal-1")
        );

        assertThat(messagingTemplate.sent)
                .filteredOn(s -> s.user().equals(advisor1.getEmail()))
                .isEmpty();
        assertThat(messagingTemplate.sent)
                .filteredOn(s -> s.user().equals(student.getEmail()) && s.destination().equals("/queue/messages"))
                .hasSize(1);
    }

    @Test
    @DisplayName("MongoDB thật: hai luồng đánh dấu đã đọc đua song song giữ nguyên mốc mới nhất và không trả về mốc cũ sai lệch")
    void markConversationAsRead_ConcurrentTabsRace_PreservesMaxAndReturnsActualWatermark() throws Exception {
        DirectConversation conv = conversationRepository.insert(new DirectConversation(studentId, advisorId1));

        Instant olderTime = Instant.parse("2026-11-24T10:05:00Z");
        Instant newerTime = Instant.parse("2026-11-24T10:10:00Z");

        UserMessage msg1 = new UserMessage(conv.getId(), advisorId1, AccountRole.ADVISOR, "Tin 1");
        ReflectionTestUtils.setField(msg1, "createdAt", olderTime);
        UserMessage msg2 = new UserMessage(conv.getId(), advisorId1, AccountRole.ADVISOR, "Tin 2");
        ReflectionTestUtils.setField(msg2, "createdAt", newerTime);
        messageRepository.saveAll(List.of(msg1, msg2));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        MarkChatReadResponse olderRes;
        MarkChatReadResponse newerRes;

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<MarkChatReadResponse> f1 = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return chatService.markConversationAsRead(
                        studentId,
                        new MarkChatReadRequest(advisorId1, msg1.getId(), null)
                );
            });
            Future<MarkChatReadResponse> f2 = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return chatService.markConversationAsRead(
                        studentId,
                        new MarkChatReadRequest(advisorId1, msg2.getId(), null)
                );
            });

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            olderRes = f1.get(10, TimeUnit.SECONDS);
            newerRes = f2.get(10, TimeUnit.SECONDS);
        }

        assertThat(newerRes.updated()).isTrue();
        assertThat(newerRes.lastReadAt()).isEqualTo(newerTime);
        if (!olderRes.updated()) {
            assertThat(olderRes.lastReadAt()).isEqualTo(newerTime);
        } else {
            assertThat(olderRes.lastReadAt()).isEqualTo(olderTime);
        }

        messagingTemplate.sent.clear();

        MarkChatReadResponse staleRes = chatService.markConversationAsRead(
                studentId,
                new MarkChatReadRequest(advisorId1, msg1.getId(), null)
        );
        assertThat(staleRes.updated()).isFalse();
        assertThat(staleRes.lastReadAt()).isEqualTo(newerTime);
        assertThat(messagingTemplate.sent).isEmpty();

        DirectConversation reloaded = mongoTemplate.findById(conv.getId(), DirectConversation.class);
        assertThat(reloaded).isNotNull();
        assertThat(reloaded.getStudentLastReadAt()).isEqualTo(newerTime);

        MarkChatReadResponse initialCheck = chatService.markConversationAsRead(
                advisorId1,
                new MarkChatReadRequest(studentId, msg1.getId(), null)
        );
        assertThat(initialCheck.updated()).isTrue();
        assertThat(messagingTemplate.sent)
                .extracting(SentFrame::destination)
                .containsOnly("/queue/read-receipts");
        assertThat(messagingTemplate.sent)
                .allMatch(f -> f.payload() instanceof ChatReadReceiptEvent);
    }

    @Test
    @DisplayName("MongoDB thật: getConversations chạy Aggregation tính chính xác unreadCount theo studentLastReadAt")
    void getConversations_RealMongoAggregation_ComputesAccurateUnreadCounts() {
        Instant t1 = Instant.parse("2026-11-24T10:00:00Z");
        Instant t2 = Instant.parse("2026-11-24T10:01:00Z");
        Instant t3 = Instant.parse("2026-11-24T10:02:00Z");
        Instant t4 = Instant.parse("2026-11-24T10:03:00Z");

        DirectConversation conv1 = new DirectConversation(studentId, advisorId1);
        ReflectionTestUtils.setField(conv1, "lastMessage", "Em phản hồi lại nhé");
        ReflectionTestUtils.setField(conv1, "lastMessageAt", t4);
        ReflectionTestUtils.setField(conv1, "studentLastReadAt", t1);
        conversationRepository.insert(conv1);

        DirectConversation conv2 = new DirectConversation(studentId, advisorId2);
        ReflectionTestUtils.setField(conv2, "lastMessage", "Đã giải quyết xong");
        ReflectionTestUtils.setField(conv2, "lastMessageAt", t2);
        ReflectionTestUtils.setField(conv2, "studentLastReadAt", t2);
        conversationRepository.insert(conv2);

        UserMessage c1Advisor1 = msgAt(conv1.getId(), advisorId1, AccountRole.ADVISOR, "Tin cũ đã đọc", t1);
        UserMessage c1Advisor2 = msgAt(conv1.getId(), advisorId1, AccountRole.ADVISOR, "Chưa đọc 1", t2);
        UserMessage c1Advisor3 = msgAt(conv1.getId(), advisorId1, AccountRole.ADVISOR, "Chưa đọc 2", t3);
        UserMessage c1Student4 = msgAt(conv1.getId(), studentId, AccountRole.STUDENT, "Tin của chính mình", t4);
        UserMessage c2Advisor1 = msgAt(conv2.getId(), advisorId2, AccountRole.ADVISOR, "Đã đọc 1", t1);
        UserMessage c2Advisor2 = msgAt(conv2.getId(), advisorId2, AccountRole.ADVISOR, "Đã đọc 2", t2);
        messageRepository.saveAll(List.of(c1Advisor1, c1Advisor2, c1Advisor3, c1Student4, c2Advisor1, c2Advisor2));

        List<ChatConversationResponse> responses = chatService.getConversations(studentId);
        assertThat(responses).hasSize(2);

        ChatConversationResponse r1 = responses.stream()
                .filter(r -> r.conversationId().equals(conv1.getId()))
                .findFirst()
                .orElseThrow();
        ChatConversationResponse r2 = responses.stream()
                .filter(r -> r.conversationId().equals(conv2.getId()))
                .findFirst()
                .orElseThrow();

        assertThat(r1.unreadCount()).isEqualTo(2L);
        assertThat(r2.unreadCount()).isEqualTo(0L);
    }

    @Test
    @DisplayName("MongoDB thật: xóa phía tôi ẩn đúng tin cuối & ranh giới trang phía người gửi, giữ nguyên phía người nhận")
    void hideMessageForMe_RealMongo_PerViewerPreviewAndPagination() {
        DirectConversation conv = conversationRepository.insert(new DirectConversation(studentId, advisorId1));
        Instant t1 = Instant.parse("2026-12-01T08:00:00Z");
        Instant t2 = Instant.parse("2026-12-01T08:01:00Z");
        Instant t3 = Instant.parse("2026-12-01T08:02:00Z");

        UserMessage m1 = msgAt(conv.getId(), studentId, AccountRole.STUDENT, "Tin 1 của SV", t1);
        UserMessage m2 = msgAt(conv.getId(), advisorId1, AccountRole.ADVISOR, "Tin 2 của TVV", t2);
        UserMessage m3 = msgAt(conv.getId(), studentId, AccountRole.STUDENT, "Tin cuối 3 của SV", t3);
        messageRepository.saveAll(List.of(m1, m2, m3));

        chatService.hideMessageForMe(studentId, m3.getId());

        var studentHistory = chatService.getHistory(studentId, advisorId1, 0, 2);
        assertThat(studentHistory.messages()).extracting(m -> m.message())
                .containsExactly("Tin 1 của SV", "Tin 2 của TVV");
        assertThat(studentHistory.hasNext()).isFalse();

        var studentConvs = chatService.getConversations(studentId);
        assertThat(studentConvs).hasSize(1);
        assertThat(studentConvs.getFirst().lastMessage()).isEqualTo("Tin 2 của TVV");
        assertThat(studentConvs.getFirst().lastMessageAt()).isEqualTo(t2);

        var advisorHistory = chatService.getHistory(advisorId1, studentId, 0, 2);
        assertThat(advisorHistory.messages()).extracting(m -> m.message())
                .containsExactly("Tin 2 của TVV", "Tin cuối 3 của SV");
        assertThat(advisorHistory.hasNext()).isTrue();

        var advisorConvs = chatService.getConversations(advisorId1);
        assertThat(advisorConvs).hasSize(1);
        assertThat(advisorConvs.getFirst().lastMessage()).isEqualTo("Tin cuối 3 của SV");
        assertThat(advisorConvs.getFirst().unreadCount()).isEqualTo(2L);
    }

    @Test
    @DisplayName("MongoDB thật: thu hồi trong 120s xóa cả hai phía, giảm unreadCount, chặn quá hạn và retry không hồi sinh")
    void recallMessage_RealMongo_WithinWindowOverdueAndRetry() {
        DirectConversation conv = conversationRepository.insert(new DirectConversation(studentId, advisorId1));
        Instant now = Instant.now();
        final UserMessage oldMsg = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Tin cũ hợp lệ", "old-cid");
        ReflectionTestUtils.setField(oldMsg, "createdAt", now.minusSeconds(300));
        ReflectionTestUtils.setField(oldMsg, "updatedAt", now.minusSeconds(300));

        UserMessage recentMsg = new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Tin vừa gửi", "recent-cid");
        ReflectionTestUtils.setField(recentMsg, "createdAt", now.minusSeconds(20));
        ReflectionTestUtils.setField(recentMsg, "updatedAt", now.minusSeconds(20));
        messageRepository.saveAll(List.of(oldMsg, recentMsg));

        assertThatThrownBy(() -> chatService.recallMessage(studentId, oldMsg.getId()))
                .isInstanceOf(RecallWindowExpiredException.class);

        chatService.recallMessage(studentId, recentMsg.getId());

        var studentHistory = chatService.getHistory(studentId, advisorId1, 0, 10);
        assertThat(studentHistory.messages()).extracting(m -> m.message()).containsExactly("Tin cũ hợp lệ");

        var advisorHistory = chatService.getHistory(advisorId1, studentId, 0, 10);
        assertThat(advisorHistory.messages()).extracting(m -> m.message()).containsExactly("Tin cũ hợp lệ");

        var advisorConvs = chatService.getConversations(advisorId1);
        assertThat(advisorConvs).hasSize(1);
        assertThat(advisorConvs.getFirst().lastMessage()).isEqualTo("Tin cũ hợp lệ");
        assertThat(advisorConvs.getFirst().unreadCount()).isEqualTo(1L);

        messagingTemplate.sent.clear();
        chatService.sendPrivateMessage(studentId, new SendChatMessageRequest(advisorId1, "Tin vừa gửi", "recent-cid"));
        assertThat(messagingTemplate.sent)
                .anySatisfy(frame -> {
                    assertThat(frame.user()).isEqualTo(student.getEmail());
                    assertThat(frame.destination()).isEqualTo("/queue/message-changes");
                })
                .noneMatch(frame -> "/queue/messages".equals(frame.destination()));
    }

    @Test
    void inactiveDepartmentBlocksReopeningClearedChatUntilAdvisorReplies() {
        var first = new SendChatMessageRequest(advisorId1, "Em chào thầy", "first");
        chatService.sendPrivateMessage(studentId, first);
        var history = chatService.getHistory(studentId, advisorId1, 0, 10);
        chatService.clearConversation(studentId, history.conversationId(), null);
        when(advisorProfileRepository.existsByAccount_IdAndDepartment_Status(advisorId1, CatalogStatus.ACTIVE))
                .thenReturn(false);
        messagingTemplate.sent.clear();

        chatService.sendPrivateMessage(studentId, first);
        var next = new SendChatMessageRequest(advisorId1, "Em cần tư vấn", "next");
        assertThatThrownBy(() -> chatService.sendPrivateMessage(studentId, next))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(messagingTemplate.sent).isEmpty();
        assertThat(chatService.getConversations(studentId)).isEmpty();
        assertThat(chatService.getHistory(advisorId1, studentId, 0, 10).messages()).hasSize(1);

        chatService.sendPrivateMessage(advisorId1, new SendChatMessageRequest(studentId, "Chào em", "reply"));
        chatService.sendPrivateMessage(studentId, next);
        var resumed = chatService.getHistory(studentId, advisorId1, 0, 10);
        assertThat(resumed.conversationId()).isEqualTo(history.conversationId());
        assertThat(resumed.messages()).hasSize(2);
        assertThat(chatService.getHistory(advisorId1, studentId, 0, 10).messages()).hasSize(3);
    }

    @Test
    void reopeningAfterAdvisorRecallsOnlyReplyRequiresActiveDepartment() {
        String id = conversationRepository.insert(new DirectConversation(studentId, advisorId1)).getId();
        Instant cutoff = Instant.parse("2026-12-01T08:00:00Z");
        serviceAt(cutoff).clearConversation(studentId, id, null);
        var reply = messageRepository.save(msgAt(id, advisorId1, AccountRole.ADVISOR, "Chào em", cutoff.plusMillis(1)));
        serviceAt(cutoff.plusSeconds(1)).recallMessage(advisorId1, reply.getId());
        when(advisorProfileRepository.existsByAccount_IdAndDepartment_Status(advisorId1, CatalogStatus.ACTIVE))
                .thenReturn(false, true);

        var request = new SendChatMessageRequest(advisorId1, "Em cần tư vấn", "reopen");
        assertThatThrownBy(() -> chatService.sendPrivateMessage(studentId, request))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        chatService.sendPrivateMessage(studentId, request);
        assertThat(chatService.getHistory(studentId, advisorId1, 0, 10).messages()).hasSize(1);
    }

    @Test
    void inactiveDepartmentBlocksNewSelectionButKeepsHistoryAndForwardRetry() {
        AIConversation source = conversationRepository.insert(new AIConversation(studentId, "Học phí", null));
        UserMessage question = new UserMessage(source.getId(), studentId, AccountRole.STUDENT, "Hạn đóng học phí?");
        AIMessage answer = new AIMessage(source.getId(), "Ngày 15.", List.of(), null, question.getId());
        messageRepository.saveAll(List.of(question, answer));
        var sent = new ForwardAiMessageRequest(advisorId1, answer.getId(), null, "sent");
        var original = chatService.forwardAiMessage(studentId, sent).message();

        when(advisorProfileRepository.existsByAccount_IdAndDepartment_Status(any(), eq(CatalogStatus.ACTIVE)))
                .thenReturn(false);

        assertThatThrownBy(() -> chatService.sendPrivateMessage(studentId,
                new SendChatMessageRequest(advisorId2, "Xin chào")))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        for (UUID id : List.of(advisorId1, advisorId2)) {
            var forward = new ForwardAiMessageRequest(id, answer.getId(), null, "new");
            assertThatThrownBy(() -> chatService.forwardAiMessage(studentId, forward))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        }
        assertThat(chatService.forwardAiMessage(studentId, sent).message().messageId()).isEqualTo(original.messageId());
        assertThat(chatService.getHistory(advisorId1, studentId, 0, 10).messages()).hasSize(1);
        assertThat(conversationRepository.findByStudentIdAndConversationType(studentId.toString(), "ADVISOR"))
                .hasSize(1);
    }

    @Test
    @DisplayName("MongoDB thật: chuyển tiếp Q&A giữ bản sao độc lập khi xóa nguồn AI và thu hồi bản đích sạch sẽ")
    void forwardAiMessage_RealMongo_IndependentSnapshotAndRecall() {
        AIConversation aiConv = conversationRepository.insert(new AIConversation(studentId, "Học phí", null));
        UserMessage question = new UserMessage(aiConv.getId(), studentId, AccountRole.STUDENT, "Hạn đóng học phí?");
        AIMessage answer = new AIMessage(aiConv.getId(), "Hạn đóng là trước ngày 15.", List.of(), null, question.getId());
        messageRepository.saveAll(List.of(question, answer));

        var created = chatService.forwardAiMessage(
                studentId,
                new ForwardAiMessageRequest(advisorId1, answer.getId(), "Em nhờ thầy xác nhận", "fwd-mongo-1")
        );
        assertThat(created.created()).isTrue();
        assertThat(created.message().messageType()).isEqualTo("FORWARDED_AI");

        Document stored = mongoTemplate.getCollection("messages")
                .find(new Document("_id", created.message().messageId())).first();
        assertThat(stored).isNotNull();
        assertThat(stored.get("forwarded_context", Document.class)).isEqualTo(new Document()
                .append("source_conversation_id", aiConv.getId())
                .append("source_question_message_id", question.getId())
                .append("source_ai_message_id", answer.getId())
                .append("question", question.getContent())
                .append("answer", answer.getContent()));

        aiConv.softDelete();
        conversationRepository.save(aiConv);
        question.deleteMessage();
        answer.deleteMessage();
        messageRepository.saveAll(List.of(question, answer));

        var advisorHistory = chatService.getHistory(advisorId1, studentId, 0, 10);
        assertThat(advisorHistory.messages()).hasSize(1);
        assertThat(advisorHistory.messages().getFirst().forwardedContext().question()).isEqualTo("Hạn đóng học phí?");

        var replayed = chatService.forwardAiMessage(
                studentId,
                new ForwardAiMessageRequest(advisorId1, answer.getId(), "Em nhờ thầy xác nhận", "fwd-mongo-1")
        );
        assertThat(replayed.created()).isFalse();
        assertThat(replayed.message().messageId()).isEqualTo(created.message().messageId());

        chatService.recallMessage(studentId, created.message().messageId());
        assertThat(chatService.getHistory(advisorId1, studentId, 0, 10).messages()).isEmpty();
        UserMessage persistedAfterRecall = (UserMessage) messageRepository.findById(created.message().messageId()).orElseThrow();
        assertThat(persistedAfterRecall.getSourceConversationId()).isNull();
        assertThat(persistedAfterRecall.getSourceQuestionMessageId()).isNull();
        assertThat(persistedAfterRecall.getSourceAiMessageId()).isNull();
        assertThat(persistedAfterRecall.getForwardedQuestion()).isNull();
        assertThat(persistedAfterRecall.getForwardedAnswer()).isNull();
        assertThat(persistedAfterRecall.getContent()).isEmpty();
    }

    @Test
    @DisplayName("MongoDB thật: đọc bản sao chuyển tiếp cũ và tin thường không có ngữ cảnh")
    void forwardAiMessage_RealMongo_ReadsLegacySnapshotAndPlainMessage() {
        DirectConversation conv = conversationRepository.insert(new DirectConversation(studentId, advisorId1));
        UserMessage plain = messageRepository.insert(
                new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Em chào thầy")
        );
        UserMessage legacy = messageRepository.insert(
                new UserMessage(conv.getId(), studentId, AccountRole.STUDENT, "Nhờ thầy xác nhận", "legacy-forward")
        );
        Document context = new Document("source_conversation_id", "deleted-ai-conversation")
                .append("source_question_message_id", "old-question")
                .append("source_ai_message_id", "old-answer")
                .append("question", "Điều kiện xét tốt nghiệp?")
                .append("answer", "Sinh viên cần tích lũy đủ tín chỉ.");
        mongoTemplate.getCollection("messages").updateOne(
                new Document("_id", legacy.getId()),
                new Document("$set", new Document("message_type", "FORWARDED_AI").append("forwarded_context", context))
        );

        var history = chatService.getHistory(advisorId1, studentId, 0, 10).messages();
        var oldForward = history.stream().filter(message -> message.messageId().equals(legacy.getId())).findFirst().orElseThrow();
        assertThat(oldForward.forwardedContext().sourceConversationId()).isEqualTo("deleted-ai-conversation");
        assertThat(oldForward.forwardedContext().sourceQuestionMessageId()).isEqualTo("old-question");
        assertThat(oldForward.forwardedContext().sourceAiMessageId()).isEqualTo("old-answer");
        assertThat(oldForward.forwardedContext().question()).isEqualTo(context.getString("question"));
        assertThat(oldForward.forwardedContext().answer()).isEqualTo(context.getString("answer"));
        assertThat(history.stream().filter(message -> message.messageId().equals(plain.getId())).findFirst().orElseThrow()
                .forwardedContext()).isNull();

        chatService.recallMessage(studentId, legacy.getId());
        Document recalled = mongoTemplate.getCollection("messages").find(new Document("_id", legacy.getId())).first();
        assertThat(recalled).doesNotContainKey("forwarded_context");
    }

    @Test
    @DisplayName("MongoDB thật: gửi lại mã chuyển tiếp đã xóa một phía không trả nội dung hoặc tạo thêm tin")
    void forwardAiMessage_RealMongo_RetryAfterHideRejectsReplay() {
        AIConversation aiConv = conversationRepository.insert(new AIConversation(studentId, "Học phí", null));
        UserMessage question = new UserMessage(aiConv.getId(), studentId, AccountRole.STUDENT, "Hạn đóng học phí?");
        AIMessage answer = new AIMessage(aiConv.getId(), "Hạn đóng là trước ngày 15.", List.of(), null, question.getId());
        messageRepository.saveAll(List.of(question, answer));

        ForwardAiMessageRequest request = new ForwardAiMessageRequest(
                advisorId1, answer.getId(), "Em nhờ thầy xác nhận", "fwd-mongo-hidden"
        );
        var sent = chatService.forwardAiMessage(studentId, request).message();
        chatService.hideMessageForMe(studentId, sent.messageId());
        assertThat(chatService.getHistory(studentId, advisorId1, 0, 10).messages()).isEmpty();
        messagingTemplate.sent.clear();

        assertThatThrownBy(() -> chatService.forwardAiMessage(studentId, request))
                .isInstanceOfSatisfying(ResponseStatusException.class, exception -> {
                    assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(exception.getReason()).isEqualTo("Forwarded message is hidden for the sender");
                });

        assertThat(messagingTemplate.sent).isEmpty();
        assertThat(chatService.getHistory(studentId, advisorId1, 0, 10).messages()).isEmpty();
        assertThat(chatService.getHistory(advisorId1, studentId, 0, 10).messages())
                .singleElement()
                .satisfies(message -> {
                    assertThat(message.messageId()).isEqualTo(sent.messageId());
                    assertThat(message.forwardedContext()).isEqualTo(sent.forwardedContext());
                });
        assertThat(mongoTemplate.count(
                new Query(Criteria.where("conversation_id").is(sent.conversationId())),
                ChatMessage.class
        )).isEqualTo(1L);
    }

    @Test
    void advisorAvatarAccessFollowsVisibleConversationAfterClearAndRecall() {
        assertThat(chatService.hasVisibleConversation(studentId, advisorId1)).isFalse();
        String id = conversationRepository.insert(new DirectConversation(studentId, advisorId1)).getId();
        Instant cutoff = Instant.parse("2026-12-01T08:00:00Z");
        messageRepository.save(msgAt(id, studentId, AccountRole.STUDENT, "Tin cũ", cutoff));
        assertThat(chatService.hasVisibleConversation(studentId, advisorId1)).isTrue();
        assertThat(chatService.hasVisibleConversation(studentId, advisorId2)).isFalse();

        serviceAt(cutoff).clearConversation(advisorId1, id, null);
        assertThat(chatService.hasVisibleConversation(studentId, advisorId1)).isFalse();
        UserMessage next = messageRepository.save(msgAt(id, studentId, AccountRole.STUDENT, "Tin mới", cutoff.plusMillis(1)));
        assertThat(chatService.hasVisibleConversation(studentId, advisorId1)).isTrue();
        serviceAt(cutoff.plusSeconds(1)).recallMessage(studentId, next.getId());
        assertThat(chatService.hasVisibleConversation(studentId, advisorId1)).isFalse();
    }

    @Test
    void clearConversation_OnlyHidesThroughCutoffAndDoesNotMarkRead() {
        String id = conversationRepository.insert(new DirectConversation(studentId, advisorId1)).getId();
        Instant cutoff = Instant.parse("2026-12-01T08:00:00Z");
        UserMessage read = msgAt(id, advisorId1, AccountRole.ADVISOR, "Đã đọc", cutoff.minusMillis(2));
        UserMessage old = msgAt(id, studentId, AccountRole.STUDENT, "Tin cũ", cutoff.minusMillis(1));
        UserMessage boundary = msgAt(id, advisorId1, AccountRole.ADVISOR, "Cùng mili giây", cutoff);
        messageRepository.saveAll(List.of(read, old, boundary));
        chatService.markConversationAsRead(studentId, new MarkChatReadRequest(advisorId1, read.getId(), null));
        messagingTemplate.sent.clear();

        var cleared = serviceAt(cutoff).clearConversation(studentId, id, null);
        assertThat(cleared.clearedAt()).isEqualTo(cutoff);
        assertThat(cleared.partnerId()).isEqualTo(advisorId1.toString());
        var delayedRead = new MarkChatReadRequest(advisorId1, boundary.getId(), null);
        assertThat(chatService.markConversationAsRead(studentId, delayedRead).updated()).isFalse();
        assertThat(messagingTemplate.sent).containsExactly(
                new SentFrame(student.getEmail(), "/queue/conversation-cleared", cleared)
        );
        var empty = chatService.getHistory(studentId, advisorId1, 0, 10);
        assertThat(empty.conversationId()).isEqualTo(id);
        assertThat(empty.clearedAt()).isEqualTo(cutoff);
        assertThat(empty.myLastReadAt()).isEqualTo(read.getCreatedAt());
        assertThat(empty.messages()).isEmpty();
        assertThat(chatService.getConversations(studentId)).isEmpty();
        var partner = chatService.getHistory(advisorId1, studentId, 0, 10);
        assertThat(partner.messages()).hasSize(3);
        assertThat(partner.partnerLastReadAt()).isEqualTo(read.getCreatedAt());
        assertThat(partner.clearedAt()).isNull();
        assertThat(chatService.getConversations(advisorId1).getFirst().unreadCount()).isOne();

        UserMessage first = msgAt(id, advisorId1, AccountRole.ADVISOR, "Tin mới", cutoff.plusMillis(1));
        UserMessage last = msgAt(id, advisorId1, AccountRole.ADVISOR, "Tin cuối", cutoff.plusMillis(2));
        messageRepository.saveAll(List.of(first, last));
        var page = chatService.getHistory(studentId, advisorId1, 0, 1);
        assertThat(page.hasNext()).isTrue();
        assertThat(page.messages().getFirst().message()).isEqualTo("Tin cuối");
        var next = chatService.getHistory(studentId, advisorId1, 1, 1);
        assertThat(next.hasNext()).isFalse();
        assertThat(next.messages().getFirst().message()).isEqualTo("Tin mới");
        var preview = chatService.getConversations(studentId).getFirst();
        assertThat(preview.lastMessage()).isEqualTo("Tin cuối");
        assertThat(preview.unreadCount()).isEqualTo(2);
        assertThat(preview.clearedAt()).isEqualTo(cutoff);
        chatService.markConversationAsRead(studentId, new MarkChatReadRequest(advisorId1, first.getId(), null));
        assertThat(chatService.getConversations(studentId).getFirst().unreadCount()).isOne();
    }

    @Test
    void clearConversation_RetryAfterLostResponseKeepsNewMessages() {
        String id = conversationRepository.insert(new DirectConversation(studentId, advisorId1)).getId();
        Instant first = Instant.parse("2026-12-01T08:00:00Z");
        Instant second = first.plusSeconds(1);
        serviceAt(first).clearConversation(advisorId1, id, null);
        var cleared = serviceAt(second).clearConversation(advisorId1, id, first);
        messageRepository.insert(msgAt(id, studentId, AccountRole.STUDENT, "Tin sau khi xóa", second.plusMillis(1)));
        messagingTemplate.sent.clear();

        var retry = serviceAt(second.plusSeconds(5));
        assertThat(retry.clearConversation(advisorId1, id, null)).isEqualTo(cleared);
        assertThat(retry.clearConversation(advisorId1, id, first)).isEqualTo(cleared);
        assertThat(serviceAt(first).clearConversation(advisorId1, id, second)).isEqualTo(cleared);
        assertThatThrownBy(() -> retry.clearConversation(advisorId1, id, second.plusMillis(1)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(messagingTemplate.sent).isEmpty();
        assertThat(chatService.getHistory(advisorId1, studentId, 0, 10).messages()).hasSize(1);
        assertThat(chatService.getConversations(advisorId1).getFirst().unreadCount()).isOne();
    }

    @Test
    void clearConversation_ConcurrentTabsAndBothParticipantsKeepIndependentCutoffs() throws Exception {
        String id = conversationRepository.insert(new DirectConversation(studentId, advisorId1)).getId();
        Instant previous = Instant.parse("2026-12-01T08:00:00Z");
        serviceAt(previous).clearConversation(studentId, id, null);
        messagingTemplate.sent.clear();
        Instant advisorCutoff = previous.plusSeconds(10);
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(5)) {
            List<Future<Instant>> tabs = new java.util.ArrayList<>();
            for (int i = 1; i <= 4; i++) {
                var tab = serviceAt(previous.plusSeconds(i));
                tabs.add(pool.submit(() -> {
                    start.await();
                    return tab.clearConversation(studentId, id, previous).clearedAt();
                }));
            }
            var advisor = pool.submit(() -> {
                start.await();
                return serviceAt(advisorCutoff).clearConversation(advisorId1, id, null);
            });
            start.countDown();
            assertThat(advisor.get(10, TimeUnit.SECONDS).clearedAt()).isEqualTo(advisorCutoff);
            Instant applied = tabs.getFirst().get(10, TimeUnit.SECONDS);
            assertThat(applied).isAfter(previous);
            for (var tab : tabs) {
                assertThat(tab.get(10, TimeUnit.SECONDS)).isEqualTo(applied);
            }
            var stored = mongoTemplate.findById(id, DirectConversation.class);
            assertThat(stored.getStudentClearedAt()).isEqualTo(applied);
            assertThat(stored.getAdvisorClearedAt()).isEqualTo(advisorCutoff);
        }
        assertThat(messagingTemplate.sent).extracting(SentFrame::user)
                .containsExactlyInAnyOrder(student.getEmail(), advisor1.getEmail());
    }

    @Test
    void clearConversation_ConcurrentSendUsesPersistedMessageTime() throws Exception {
        String id = conversationRepository.insert(new DirectConversation(studentId, advisorId1)).getId();
        messageRepository.insert(msgAt(id, advisorId1, AccountRole.ADVISOR, "Tin cũ", Instant.now().minusSeconds(5)));
        CountDownLatch start = new CountDownLatch(1);
        Instant cutoff;
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            var clear = pool.submit(() -> {
                start.await();
                return chatService.clearConversation(studentId, id, null);
            });
            var send = pool.submit(() -> {
                start.await();
                chatService.sendPrivateMessage(advisorId1, new SendChatMessageRequest(studentId, "Tin mới", "race-clear"));
                return null;
            });
            start.countDown();
            cutoff = clear.get(10, TimeUnit.SECONDS).clearedAt();
            send.get(10, TimeUnit.SECONDS);
        }
        var partner = chatService.getHistory(advisorId1, studentId, 0, 10);
        assertThat(partner.conversationId()).isEqualTo(id);
        assertThat(partner.messages()).hasSize(2);
        var sent = partner.messages().getLast();
        var history = chatService.getHistory(studentId, advisorId1, 0, 10);
        assertThat(history.clearedAt()).isEqualTo(cutoff);
        if (sent.createdAt().isAfter(cutoff)) {
            assertThat(history.messages()).extracting(m -> m.messageId()).containsExactly(sent.messageId());
            assertThat(chatService.getConversations(studentId).getFirst().unreadCount()).isOne();
        } else {
            assertThat(history.messages()).isEmpty();
            assertThat(chatService.getConversations(studentId)).isEmpty();
        }
    }

    @Test
    void clearConversation_PreventsReplayingOrChangingOldMessages() {
        AIConversation ai = conversationRepository.insert(new AIConversation(studentId, "Học phí", null));
        UserMessage question = new UserMessage(ai.getId(), studentId, AccountRole.STUDENT, "Hạn đóng học phí?");
        AIMessage answer = new AIMessage(ai.getId(), "Ngày 15.", List.of(), null, question.getId());
        messageRepository.saveAll(List.of(question, answer));
        var forward = new ForwardAiMessageRequest(advisorId1, answer.getId(), "Nhờ thầy xác nhận", "fwd-clear");
        var sent = chatService.forwardAiMessage(studentId, forward).message();
        var direct = new SendChatMessageRequest(advisorId1, "Em cảm ơn", "direct-clear");
        chatService.sendPrivateMessage(studentId, direct);
        chatService.clearConversation(studentId, sent.conversationId(), null);
        messagingTemplate.sent.clear();

        chatService.sendPrivateMessage(studentId, direct);
        assertThatThrownBy(() -> chatService.forwardAiMessage(studentId, forward))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> chatService.recallMessage(studentId, sent.messageId()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> chatService.hideMessageForMe(studentId, sent.messageId()))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThat(messagingTemplate.sent).isEmpty();
        assertThat(chatService.getHistory(studentId, advisorId1, 0, 10).messages()).isEmpty();
        assertThat(chatService.getHistory(advisorId1, studentId, 0, 10).messages()).hasSize(2);
    }

    @Test
    void forwardAiMessage_ClearedAfterInsert_StillDeliversOnceWithoutReturningHiddenContent() {
        String id = conversationRepository.insert(new DirectConversation(studentId, advisorId1)).getId();
        AIConversation ai = conversationRepository.insert(new AIConversation(studentId, "Học phí", null));
        UserMessage question = new UserMessage(ai.getId(), studentId, AccountRole.STUDENT, "Hạn đóng học phí?");
        AIMessage answer = new AIMessage(ai.getId(), "Ngày 15.", List.of(), null, question.getId());
        messageRepository.saveAll(List.of(question, answer));
        var request = new ForwardAiMessageRequest(advisorId1, answer.getId(), "Nhờ thầy xác nhận", "clear-after-insert");

        // Tab khác xóa hội thoại ngay sau khi MongoDB lưu tin và trước khi phát sự kiện.
        ChatMessageRepository messages = mock(ChatMessageRepository.class, delegatesTo(messageRepository));
        doAnswer(invocation -> {
            UserMessage saved = messageRepository.insert((UserMessage) invocation.getArgument(0));
            serviceAt(saved.getCreatedAt()).clearConversation(studentId, id, null);
            return saved;
        }).when(messages).insert(any(UserMessage.class));
        var service = new ChatServiceImpl(accountRepository, advisorProfileRepository, departmentRepository,
                messagingTemplate, conversationRepository, messages, mongoTemplate);

        var result = service.forwardAiMessage(studentId, request);
        assertThat(result.created()).isTrue();
        assertThat(result.message()).isNull();
        assertThatThrownBy(() -> chatService.forwardAiMessage(studentId, request))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(chatService.getHistory(studentId, advisorId1, 0, 10).messages()).isEmpty();
        var received = chatService.getHistory(advisorId1, studentId, 0, 10).messages();
        assertThat(received).hasSize(1);
        assertThat(received.getFirst().forwardedContext().answer()).isEqualTo("Ngày 15.");
        assertThat(messagingTemplate.sent).filteredOn(frame -> frame.destination().equals("/queue/messages"))
                .extracting(SentFrame::user).containsExactly(advisor1.getEmail());
    }

    @Test
    void clearConversation_RejectsNonMembersBlockedUsersAdminsAndAiConversations() {
        String id = conversationRepository.insert(new DirectConversation(studentId, advisorId1)).getId();
        String aiId = conversationRepository.insert(new AIConversation(studentId, "Học phí", null)).getId();
        assertThatThrownBy(() -> chatService.clearConversation(studentId, UUID.randomUUID().toString(), null))
                .isInstanceOfSatisfying(ResponseStatusException.class, ex -> {
                    assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(ex.getReason()).isEqualTo("Conversation not found");
                });
        assertThatThrownBy(() -> chatService.clearConversation(advisorId2, id, null))
                .hasMessageContaining("Conversation not found")
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> chatService.clearConversation(studentId, aiId, null))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        UUID adminId = UUID.randomUUID();
        Account admin = createAccount(adminId, "Admin", "admin@example.com", AccountRole.ADMIN);
        when(accountRepository.findById(adminId)).thenReturn(Optional.of(admin));
        assertThatThrownBy(() -> chatService.clearConversation(adminId, id, null))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        student.block();
        assertThatThrownBy(() -> chatService.clearConversation(studentId, id, null))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThat(messagingTemplate.sent).isEmpty();
        var stored = mongoTemplate.findById(id, DirectConversation.class);
        assertThat(stored.getStudentClearedAt()).isNull();
        assertThat(stored.getAdvisorClearedAt()).isNull();
    }

    private ChatServiceImpl serviceAt(Instant now) {
        return new ChatServiceImpl(accountRepository, advisorProfileRepository, departmentRepository,
                messagingTemplate, conversationRepository, messageRepository, mongoTemplate, Clock.fixed(now, ZoneOffset.UTC));
    }

    private void ensureEntityIndexes() {
        IndexResolver resolver = new MongoPersistentEntityIndexResolver(mongoMappingContext);
        IndexOperations convIndexOps = mongoTemplate.indexOps(ChatConversation.class);
        resolver.resolveIndexFor(ChatConversation.class).forEach(convIndexOps::createIndex);

        IndexOperations msgIndexOps = mongoTemplate.indexOps(ChatMessage.class);
        resolver.resolveIndexFor(ChatMessage.class).forEach(msgIndexOps::createIndex);
    }

    private static Account createAccount(UUID id, String fullName, String email, AccountRole role) {
        Account account = new Account(fullName, email, "hash", role, AccountAccessStatus.ACTIVE, false);
        ReflectionTestUtils.setField(account, "id", id);
        return account;
    }

    private static UserMessage msgAt(
            String conversationId,
            UUID senderId,
            AccountRole role,
            String content,
            Instant createdAt
    ) {
        UserMessage msg = new UserMessage(conversationId, senderId, role, content);
        ReflectionTestUtils.setField(msg, "createdAt", createdAt);
        ReflectionTestUtils.setField(msg, "updatedAt", createdAt);
        return msg;
    }

    private record SentFrame(String user, String destination, Object payload) {}

    private static class RecordingSimpMessagingTemplate extends SimpMessagingTemplate {
        private final CopyOnWriteArrayList<SentFrame> sent = new CopyOnWriteArrayList<>();

        RecordingSimpMessagingTemplate() {
            super(new ExecutorSubscribableChannel());
        }

        @Override
        public void convertAndSendToUser(String user, String destination, Object payload) {
            sent.add(new SentFrame(user, destination, payload));
        }
    }
}

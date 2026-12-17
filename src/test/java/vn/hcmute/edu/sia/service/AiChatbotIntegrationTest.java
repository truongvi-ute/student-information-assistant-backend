package vn.hcmute.edu.sia.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.internal.AiServiceChatRequest;
import vn.hcmute.edu.sia.dto.internal.AiServiceChatResponse;
import vn.hcmute.edu.sia.dto.internal.GuestChatSession;
import vn.hcmute.edu.sia.dto.request.SendAiMessageRequest;
import vn.hcmute.edu.sia.entity.AIConversation;
import vn.hcmute.edu.sia.entity.AIMessage;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.ChatMessage;
import vn.hcmute.edu.sia.entity.UserMessage;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.exception.AiServiceException;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.ChatConversationRepository;
import vn.hcmute.edu.sia.repository.ChatMessageRepository;
import vn.hcmute.edu.sia.repository.DocumentRepository;
import vn.hcmute.edu.sia.repository.GuestChatSessionRepository;
import vn.hcmute.edu.sia.service.implement.AiChatbotServiceImpl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
class AiChatbotIntegrationTest {

    @Autowired private GuestChatSessionRepository sessions;
    @Autowired private StringRedisTemplate redis;
    @Autowired private ChatConversationRepository conversations;
    @Autowired private ChatMessageRepository messages;
    @Autowired private MongoTemplate mongoTemplate;

    private final AccountRepository accounts = mock(AccountRepository.class);
    private final AiServiceClient ai = mock(AiServiceClient.class);
    private final String sessionId = UUID.randomUUID().toString();
    private final SendAiMessageRequest question = new SendAiMessageRequest("Điều kiện tốt nghiệp?", null);
    private final AiServiceChatResponse answer = new AiServiceChatResponse(question.question(), "Đủ tín chỉ.", List.of());
    private AiChatbotService service;

    @BeforeEach
    void setUp() {
        service = new AiChatbotServiceImpl(accounts, conversations, messages, mock(DocumentRepository.class),
                sessions, ai, mongoTemplate);
    }

    @AfterEach
    void cleanUp() {
        sessions.deleteBySessionId(sessionId);
    }

    @Test
    void concurrentLastTurn_OnlyOneRequestCallsAiAndConsumesTheTurn() throws Exception {
        sessions.save(sessionId, new GuestChatSession(2, List.of()), Duration.ofMinutes(20));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        when(ai.chat(any())).thenAnswer(invocation -> {
            started.countDown();
            assertThat(finish.await(10, TimeUnit.SECONDS)).isTrue();
            return answer;
        }).thenReturn(answer);

        try (var executor = Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> service.askGuestQuestion(sessionId, question));
            try {
                assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> service.askGuestQuestion(sessionId, question))
                        .isInstanceOfSatisfying(ResponseStatusException.class,
                                ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
                assertThat(service.getGuestSession(sessionId).remainingTurns()).isOne();
            } finally {
                finish.countDown();
            }
            assertThat(first.get(5, TimeUnit.SECONDS).response().remainingTurns()).isZero();
        }

        assertThatThrownBy(() -> service.askGuestQuestion(sessionId, question))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        verify(ai).chat(any());
        GuestChatSession saved = sessions.findBySessionId(sessionId).orElseThrow();
        assertThat(saved.usedTurns()).isEqualTo(3);
        assertThat(saved.history()).hasSize(2);
    }

    @Test
    void busySession_DoesNotBlockOtherSessionsOrAllowLateWrites() {
        String otherId = UUID.randomUUID().toString();
        GuestChatSession initial = new GuestChatSession(1, List.of());
        sessions.save(sessionId, initial, Duration.ofMinutes(20));
        sessions.save(otherId, initial, Duration.ofMinutes(20));
        when(ai.chat(any())).thenReturn(answer);
        try {
            assertThat(sessions.tryLockTurn(sessionId, "first")).isTrue();
            assertThat(service.askGuestQuestion(otherId, question).response().usedTurns()).isEqualTo(2);

            // Mô phỏng khóa hết hạn và một yêu cầu khác đã tiếp quản phiên.
            redis.delete("guest:chat:turn:" + sessionId);
            assertThat(sessions.tryLockTurn(sessionId, "second")).isTrue();
            assertThat(sessions.saveTurn(sessionId, "first", new GuestChatSession(2, List.of()),
                    Duration.ofMinutes(20))).isFalse();
            sessions.unlockTurn(sessionId, "first");
            assertThat(sessions.tryLockTurn(sessionId, "third")).isFalse();
            assertThat(sessions.findBySessionId(sessionId)).contains(initial);
        } finally {
            sessions.deleteBySessionId(otherId);
            redis.delete("guest:chat:turn:" + sessionId);
        }
    }

    @Test
    void expiredSession_RejectsLateAnswerAndStartsFreshWithoutPreviousHistory() {
        sessions.save(sessionId, new GuestChatSession(2, List.of()), Duration.ofMinutes(20));
        when(ai.chat(any())).thenAnswer(invocation -> {
            sessions.deleteBySessionId(sessionId);
            return answer;
        }).thenReturn(answer);

        assertThatThrownBy(() -> service.askGuestQuestion(sessionId, question))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(service.getGuestSession(sessionId).remainingTurns()).isEqualTo(3);
        var next = service.askGuestQuestion(sessionId, question);
        try {
            assertThat(next.sessionId()).isNotEqualTo(sessionId);
            assertThat(next.response().usedTurns()).isOne();
            assertThat(sessions.findBySessionId(next.sessionId()).orElseThrow().history()).hasSize(2);
        } finally {
            sessions.deleteBySessionId(next.sessionId());
        }
    }

    @Test
    void guestFailure_KeepsLastTurnAndAllowsImmediateRetry() {
        sessions.save(sessionId, new GuestChatSession(2, List.of()), Duration.ofMinutes(20));
        when(ai.chat(any())).thenThrow(new AiServiceException(HttpStatus.GATEWAY_TIMEOUT, "Timeout"))
                .thenReturn(answer);

        assertThatThrownBy(() -> service.askGuestQuestion(sessionId, new SendAiMessageRequest("  ", null)))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.askGuestQuestion(sessionId, question)).isInstanceOf(AiServiceException.class);
        assertThat(service.getGuestSession(sessionId).remainingTurns()).isOne();
        assertThat(service.askGuestQuestion(sessionId, question).response().remainingTurns()).isZero();
        assertThat(redis.getExpire("guest:chat:session:" + sessionId)).isBetween(1190L, 1200L);
    }

    @Test
    void partialWrite_DoesNotLeakFailedQuestionIntoHistoryTitleOrNextPrompt() {
        UUID studentId = UUID.randomUUID();
        when(accounts.findById(studentId)).thenReturn(Optional.of(new Account(
                "Sinh viên", "student@example.com", "hash", AccountRole.STUDENT, AccountAccessStatus.ACTIVE, false)));
        when(ai.chat(any())).thenAnswer(invocation -> {
            AiServiceChatRequest request = invocation.getArgument(0);
            assertThat(request.history()).isEmpty();
            return answer;
        });
        ChatMessageRepository partial = mock(ChatMessageRepository.class, delegatesTo(messages));
        doAnswer(invocation -> {
            List<ChatMessage> turn = invocation.getArgument(0);
            messages.save(turn.getFirst());
            throw new DataAccessResourceFailureException("Answer write interrupted");
        }).when(partial).saveAll(any());
        var writer = new AiChatbotServiceImpl(accounts, conversations, partial, mock(DocumentRepository.class),
                sessions, ai, mongoTemplate);
        String id = service.createConversation(studentId, null).conversationId();
        try {
            assertThatThrownBy(() -> writer.askQuestion(studentId, id, new SendAiMessageRequest("Câu lỗi", null)))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            ex -> assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
            assertThat(mongoTemplate.count(Query.query(Criteria.where("conversationId").is(id)), ChatMessage.class))
                    .isOne();
            assertThat(service.getMessages(studentId, id, 0, 10).messages()).isEmpty();
            assertThat(service.getConversations(studentId)).isEmpty();

            var turn = service.askQuestion(studentId, id, question);
            assertThat(turn.title()).isEqualTo(question.question());
            var history = service.getMessages(studentId, id, 0, 10).messages();
            assertThat(history).containsExactlyInAnyOrder(turn.studentMessage(), turn.aiMessage());
            assertThat(service.getMessages(studentId, id, 0, 2).hasNext()).isFalse();
            var older = service.getMessages(studentId, id, 1, 1);
            assertThat(older.messages()).containsExactly(history.getFirst());
            assertThat(older.hasNext()).isFalse();
            assertThat(service.getMessages(studentId, id, 0, 1).messages()).containsExactly(history.getLast());

            mongoTemplate.updateFirst(Query.query(Criteria.where("_id").is(id)),
                    new Update().unset("last_message_at").set("title", AIConversation.DEFAULT_TITLE), AIConversation.class);
            assertThat(service.getConversations(studentId)).singleElement()
                    .satisfies(item -> assertThat(item.title()).isEqualTo(question.question()));
        } finally {
            mongoTemplate.remove(Query.query(Criteria.where("conversationId").is(id)), ChatMessage.class);
            conversations.deleteById(id);
        }
    }

    @Test
    void studentHistory_KeepsInterleavedLegacyTurnsAcrossPagesAndSkipsUnansweredQuestions() {
        UUID studentId = UUID.randomUUID();
        when(accounts.findById(studentId)).thenReturn(Optional.of(new Account(
                "Sinh viên", "student@example.com", "hash", AccountRole.STUDENT, AccountAccessStatus.ACTIVE, false)));
        String id = service.createConversation(studentId, null).conversationId();
        try {
            UserMessage recent = new UserMessage(id, studentId, AccountRole.STUDENT, "Q3");
            List<ChatMessage> stored = List.of(
                    new UserMessage(id, studentId, AccountRole.STUDENT, "Q1"),
                    new UserMessage(id, studentId, AccountRole.STUDENT, "Q2"),
                    new AIMessage(id, "A1", List.of()),
                    new AIMessage(id, "A2", List.of()),
                    recent,
                    new UserMessage(id, studentId, AccountRole.STUDENT, "Câu lỗi"),
                    new AIMessage(id, "A3", List.of(), null, recent.getId()));
            for (int i = 0; i < stored.size(); i++) {
                ReflectionTestUtils.setField(stored.get(i), "createdAt", Instant.EPOCH.plusSeconds(i));
            }
            messages.saveAll(stored);

            var first = service.getMessages(studentId, id, 0, 3);
            var older = service.getMessages(studentId, id, 1, 3);
            assertThat(first.messages()).extracting(message -> message.content()).containsExactly("A2", "Q3", "A3");
            assertThat(first.hasNext()).isTrue();
            assertThat(older.messages()).extracting(message -> message.content()).containsExactly("Q1", "Q2", "A1");
            assertThat(older.hasNext()).isFalse();
            assertThat(service.getMessages(studentId, id, 2, 3).messages()).isEmpty();
            assertThat(service.getConversations(studentId)).singleElement()
                    .satisfies(item -> assertThat(item.title()).isEqualTo("Q1"));
        } finally {
            mongoTemplate.remove(Query.query(Criteria.where("conversationId").is(id)), ChatMessage.class);
            conversations.deleteById(id);
        }
    }

    @Test
    void lostWriteAcknowledgement_ReturnsAlreadySavedPairWithoutResending() {
        UUID studentId = UUID.randomUUID();
        when(accounts.findById(studentId)).thenReturn(Optional.of(new Account(
                "Sinh viên", "student@example.com", "hash", AccountRole.STUDENT, AccountAccessStatus.ACTIVE, false)));
        when(ai.chat(any())).thenReturn(answer);
        ChatMessageRepository interrupted = mock(ChatMessageRepository.class, delegatesTo(messages));
        doAnswer(invocation -> {
            List<ChatMessage> turn = invocation.getArgument(0);
            messages.saveAll(turn);
            throw new DataAccessResourceFailureException("Lost acknowledgement");
        }).when(interrupted).saveAll(any());
        var writer = new AiChatbotServiceImpl(accounts, conversations, interrupted, mock(DocumentRepository.class),
                sessions, ai, mongoTemplate);
        String id = service.createConversation(studentId, null).conversationId();
        try {
            var turn = writer.askQuestion(studentId, id, question);
            assertThat(service.getMessages(studentId, id, 0, 10).messages())
                    .containsExactlyInAnyOrder(turn.studentMessage(), turn.aiMessage());
            assertThat(service.getConversations(studentId)).singleElement()
                    .satisfies(item -> assertThat(item.lastMessage()).isEqualTo(answer.answer()));
            verify(ai).chat(any());
        } finally {
            mongoTemplate.remove(Query.query(Criteria.where("conversationId").is(id)), ChatMessage.class);
            conversations.deleteById(id);
        }
    }

    @Test
    void studentHistory_MetadataFailureKeepsSavedTurnVisibleAndPreservesFirstTitle() {
        UUID studentId = UUID.randomUUID();
        Account student = new Account("Sinh viên", "student@example.com", "hash",
                AccountRole.STUDENT, AccountAccessStatus.ACTIVE, false);
        when(accounts.findById(studentId)).thenReturn(Optional.of(student));
        when(ai.chat(any())).thenReturn(answer, new AiServiceChatResponse("Câu tiếp theo", "Trả lời mới", List.of()));
        MongoTemplate failingUpdate = mock(MongoTemplate.class);
        doThrow(new DataAccessResourceFailureException("Update failed"))
                .when(failingUpdate).updateFirst(any(Query.class), any(Update.class), eq(AIConversation.class));
        var writer = new AiChatbotServiceImpl(accounts, conversations, messages, mock(DocumentRepository.class),
                sessions, ai, failingUpdate);
        String id = service.createConversation(studentId, null).conversationId();
        String emptyId = service.createConversation(studentId, null).conversationId();
        try {
            var turn = writer.askQuestion(studentId, id, question);
            assertThat(turn.aiMessage().content()).isEqualTo(answer.answer());
            assertThat(conversations.findById(id).orElseThrow().getLastMessageAt()).isNull();
            assertThat(service.getConversations(studentId)).singleElement().satisfies(item -> {
                assertThat(item.conversationId()).isEqualTo(id);
                assertThat(item.title()).isEqualTo(question.question());
                assertThat(item.lastMessage()).isEqualTo(answer.answer());
                assertThat(item.lastMessageAt()).isEqualTo(turn.aiMessage().sentAt());
            });
            assertThat(service.getMessages(studentId, id, 0, 10).messages()).hasSize(2);
            verify(ai).chat(any());

            service.askQuestion(studentId, id, new SendAiMessageRequest("Câu tiếp theo", null));
            assertThat(service.getConversations(studentId)).singleElement().satisfies(item -> {
                assertThat(item.title()).isEqualTo(question.question());
                assertThat(item.lastMessage()).isEqualTo("Trả lời mới");
            });
        } finally {
            mongoTemplate.remove(Query.query(Criteria.where("conversationId").is(id)), ChatMessage.class);
            conversations.deleteById(id);
            conversations.deleteById(emptyId);
        }
    }

    @Test
    void studentHistory_OnlyShowsAnsweredConversationsAndPreservesEarlierTurnsOnFailure() {
        UUID studentId = UUID.randomUUID();
        Account student = new Account("Sinh viên", "student@example.com", "hash",
                AccountRole.STUDENT, AccountAccessStatus.ACTIVE, false);
        when(accounts.findById(studentId)).thenReturn(Optional.of(student));
        AiServiceException failure = new AiServiceException(HttpStatus.BAD_GATEWAY, "Unavailable");
        when(ai.chat(any())).thenThrow(failure).thenReturn(answer).thenThrow(failure);

        String id = service.createConversation(studentId, null).conversationId();
        try {
            assertThatThrownBy(() -> service.askQuestion(studentId, id, question)).isInstanceOf(AiServiceException.class);
            assertThat(service.getConversations(studentId)).isEmpty();
            assertThat(service.getMessages(studentId, id, 0, 10).messages()).isEmpty();

            service.askQuestion(studentId, id, question);
            assertThat(service.getConversations(studentId)).singleElement().satisfies(item -> {
                assertThat(item.conversationId()).isEqualTo(id);
                assertThat(item.title()).isEqualTo(question.question());
            });
            var saved = service.getMessages(studentId, id, 0, 10).messages();
            assertThat(saved).hasSize(2);
            assertThatThrownBy(() -> service.askQuestion(studentId, id, question)).isInstanceOf(AiServiceException.class);
            assertThat(service.getMessages(studentId, id, 0, 10).messages()).isEqualTo(saved);
            service.deleteConversation(studentId, id);
            assertThat(service.getConversations(studentId)).isEmpty();
        } finally {
            mongoTemplate.remove(Query.query(Criteria.where("conversationId").is(id)), ChatMessage.class);
            conversations.deleteById(id);
        }
    }
}

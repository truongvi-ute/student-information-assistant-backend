package vn.hcmute.edu.sia.service;

import java.lang.reflect.Type;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import tools.jackson.databind.ObjectMapper;
import vn.hcmute.edu.sia.dto.response.NotificationResponse;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.Document;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.NotificationType;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.DocumentRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(PostgresTestSchemaExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.data.redis.database=14")
class NotificationIntegrationTest {

    private static final String API = "/api/notifications";
    private static final String QUEUE = "/queue/notifications";

    @DynamicPropertySource
    static void registerPostgresTestSchema(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestSchemaExtension::getSchemaUrl);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.username", PostgresTestSchemaExtension::getUsername);
        registry.add("spring.datasource.password", PostgresTestSchemaExtension::getPassword);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired private WebApplicationContext context;
    @Autowired private AccountRepository accounts;
    @Autowired private DocumentRepository documents;
    @Autowired private DocumentRagRequestService requests;
    @Autowired private NotificationService notifications;
    @Autowired private RefreshTokenService tokens;
    @Autowired private TransactionTemplate transaction;
    @Autowired private SimpUserRegistry users;
    @Autowired private ObjectMapper mapper;
    @MockitoSpyBean private SimpMessagingTemplate messaging;
    @Value("${local.server.port}") private int port;

    private MockMvc mvc;
    private Account admin;
    private Account advisor;
    private Document draft;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        admin = account(AccountRole.ADMIN);
        advisor = account(AccountRole.ADVISOR);
        String id = UUID.randomUUID().toString();
        draft = documents.save(new Document(advisor, "Quy chế học vụ", "Quy định đào tạo", true,
                "quy-che.pdf", "documents/" + id + ".pdf", "application/pdf", 2048L, id.replace("-", "").repeat(2)));
    }

    @Test
    void eachActiveAdminHasAnIndependentInboxAndReadTime() throws Exception {
        Account other = account(AccountRole.ADMIN);
        Account blocked = account(AccountRole.ADMIN);
        blocked.block();
        accounts.save(blocked);
        UUID first = requests.createAddRequest(advisor.getId(), draft.getId());
        requests.rejectRequest(admin.getId(), first, "Thiếu ngày ban hành");
        UUID next = requests.createAddRequest(advisor.getId(), draft.getId());

        String auth = bearer(admin);
        var latest = notifications.getNotifications(admin.getId(), 0, 1).getContent().getFirst();
        assertThat(latest.requestId()).isEqualTo(next);
        assertThat(notifications.countUnread(blocked.getId())).isZero();
        mvc.perform(get(API).param("size", "1").param("page", "1").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].requestId").value(first.toString()))
                .andExpect(jsonPath("$.content[0].isRead").value(false));
        mvc.perform(get(API + "/unread-count").header("Authorization", auth))
                .andExpect(jsonPath("$.unreadCount").value(2));
        mvc.perform(patch(API + "/{id}/read", latest.id()).header("Authorization", bearer(other)))
                .andExpect(status().isNotFound());
        mvc.perform(patch(API + "/{id}/read", latest.id()).header("Authorization", auth))
                .andExpect(status().isNoContent());
        var read = notifications.getNotifications(admin.getId(), 0, 1).getContent().getFirst();
        assertThat(read.readAt()).isNotNull();
        mvc.perform(patch(API + "/{id}/read", latest.id()).header("Authorization", auth))
                .andExpect(status().isNoContent());
        assertThat(notifications.countUnread(admin.getId())).isEqualTo(1);
        mvc.perform(patch(API + "/read-all").header("Authorization", auth)).andExpect(status().isNoContent());
        assertThat(notifications.getNotifications(admin.getId(), 0, 1).getContent().getFirst()).isEqualTo(read);
        assertThat(notifications.countUnread(admin.getId())).isZero();
        assertThat(notifications.countUnread(other.getId())).isEqualTo(2);
        assertThat(requests.getPendingRequests()).extracting("id").contains(next);
    }

    @Test
    void onlyDocumentRolesCanReadAndUpdateTheirOwnNotifications() throws Exception {
        UUID id = requests.createAddRequest(advisor.getId(), draft.getId());
        requests.rejectRequest(admin.getId(), id, "Sai học kỳ");
        String student = bearer(account(AccountRole.STUDENT));
        mvc.perform(get(API)).andExpect(status().isUnauthorized());
        mvc.perform(get(API).header("Authorization", student)).andExpect(status().isForbidden());
        mvc.perform(patch(API + "/read-all").header("Authorization", student)).andExpect(status().isForbidden());
        mvc.perform(get(API).param("size", "101").header("Authorization", bearer(admin)))
                .andExpect(status().isBadRequest());
        mvc.perform(get(API).header("Authorization", bearer(account(AccountRole.ADVISOR))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
        mvc.perform(get(API).header("Authorization", bearer(advisor)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].requestId").value(id.toString()))
                .andExpect(jsonPath("$.content[0].type").value("DOCUMENT_REQUEST_REJECTED"));
    }

    @Test
    void rollbackDoesNotStoreOrPublishNotifications() {
        transaction.executeWithoutResult(status -> {
            requests.createAddRequest(advisor.getId(), draft.getId());
            assertThat(notifications.countUnread(admin.getId())).isOne();
            status.setRollbackOnly();
        });
        assertThat(notifications.countUnread(admin.getId())).isZero();
        verify(messaging, never()).convertAndSendToUser(eq(admin.getEmail()), eq(QUEUE), any(NotificationResponse.class));
    }

    @Test
    void invalidOrRolledBackReviewDoesNotNotifyTheAdvisor() {
        UUID id = requests.createAddRequest(advisor.getId(), draft.getId());
        assertThatThrownBy(() -> requests.rejectRequest(admin.getId(), id, "  "))
                .isInstanceOf(IllegalArgumentException.class);
        transaction.executeWithoutResult(status -> {
            requests.rejectRequest(admin.getId(), id, "Thiếu ngày ban hành");
            assertThat(notifications.countUnread(advisor.getId())).isOne();
            status.setRollbackOnly();
        });
        assertThat(notifications.countUnread(advisor.getId())).isZero();
        verify(messaging, never()).convertAndSendToUser(eq(advisor.getEmail()), eq(QUEUE), any(NotificationResponse.class));

        requests.rejectRequest(admin.getId(), id, "Thiếu chữ ký");
        assertThatThrownBy(() -> requests.rejectRequest(admin.getId(), id, "Xét duyệt lại"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(notifications.countUnread(advisor.getId())).isOne();
    }

    @Test
    void failedDeliveryStillLeavesTheNotificationAvailableAfterLogin() throws Exception {
        doThrow(new IllegalStateException("Disconnected")).when(messaging)
                .convertAndSendToUser(eq(admin.getEmail()), eq(QUEUE), any(NotificationResponse.class));
        UUID requestId = requests.createAddRequest(advisor.getId(), draft.getId());
        mvc.perform(get(API).header("Authorization", bearer(admin)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].requestId").value(requestId.toString()));
    }

    @Test
    void websocketDeliversTheSameNotificationAsTheInboxOnlyAfterCommit() throws Exception {
        var client = new WebSocketStompClient(new StandardWebSocketClient());
        client.start();
        try {
            var adminInbox = subscribe(client, admin, bearer(admin));
            var advisorInbox = subscribe(client, advisor, bearer(advisor));
            UUID requestId = transaction.execute(status -> {
                UUID id = requests.createAddRequest(advisor.getId(), draft.getId());
                verify(messaging, never()).convertAndSendToUser(eq(admin.getEmail()), eq(QUEUE), any(NotificationResponse.class));
                return id;
            });
            var submitted = adminInbox.poll(5, TimeUnit.SECONDS);
            assertThat(submitted).isEqualTo(notifications.getNotifications(admin.getId(), 0, 1).getContent().getFirst());
            assertThat(submitted.type()).isEqualTo(NotificationType.DOCUMENT_ADD_REQUESTED);
            requests.rejectRequest(admin.getId(), requestId, "  Thiếu ngày ban hành  ");
            var rejected = advisorInbox.poll(5, TimeUnit.SECONDS);
            assertThat(rejected).isEqualTo(notifications.getNotifications(advisor.getId(), 0, 1).getContent().getFirst());
            assertThat(rejected.content()).contains("Quy chế học vụ", "Thiếu ngày ban hành");
            assertThat(rejected.requestId()).isEqualTo(requestId);
        } finally {
            client.stop();
        }
    }

    @Test
    void logoutStopsNotificationsOnlyForTheSignedOutAdminSession() throws Exception {
        var first = tokens.issue(admin);
        var second = tokens.issue(admin);
        var client = new WebSocketStompClient(new StandardWebSocketClient());
        client.start();
        try {
            var firstInbox = subscribe(client, admin, "Bearer " + first.accessToken());
            var secondInbox = subscribe(client, admin, "Bearer " + second.accessToken());

            mvc.perform(post("/api/auth/logout").header("Origin", "http://localhost:3000")
                            .cookie(new Cookie("refresh_token", first.refreshToken())))
                    .andExpect(status().isNoContent());
            await().atMost(5, TimeUnit.SECONDS).until(() -> subscriptionCount(admin) == 1);
            mvc.perform(get(API).header("Authorization", "Bearer " + first.accessToken()))
                    .andExpect(status().isUnauthorized());

            UUID requestId = requests.createAddRequest(advisor.getId(), draft.getId());
            var received = secondInbox.poll(5, TimeUnit.SECONDS);
            assertThat(received).isNotNull();
            assertThat(received.requestId()).isEqualTo(requestId);
            assertThat(notifications.getNotifications(admin.getId(), 0, 10).getContent()).containsExactly(received);
            mvc.perform(get(API + "/unread-count").header("Authorization", "Bearer " + second.accessToken()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.unreadCount").value(1));
            verify(messaging).convertAndSendToUser(eq(admin.getEmail()), eq(QUEUE), any(NotificationResponse.class));
            assertThat(firstInbox).isEmpty();
            assertThat(secondInbox).isEmpty();
        } finally {
            client.stop();
        }
    }

    private BlockingQueue<NotificationResponse> subscribe(WebSocketStompClient client, Account account,
                                                          String authorization) throws Exception {
        int expected = subscriptionCount(account) + 1;
        StompHeaders headers = new StompHeaders();
        headers.set("Authorization", authorization);
        var session = client.connectAsync("ws://localhost:" + port + "/chat-websocket/websocket",
                new WebSocketHttpHeaders(), headers, new StompSessionHandlerAdapter() {}).get(5, TimeUnit.SECONDS);
        var inbox = new LinkedBlockingQueue<NotificationResponse>();
        session.subscribe("/user" + QUEUE, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return byte[].class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                inbox.add(mapper.readValue((byte[]) payload, NotificationResponse.class));
            }
        });
        await().atMost(5, TimeUnit.SECONDS).until(() -> subscriptionCount(account) == expected);
        return inbox;
    }

    private int subscriptionCount(Account account) {
        return users.findSubscriptions(subscription -> ("/user" + QUEUE).equals(subscription.getDestination())
                && account.getEmail().equals(subscription.getSession().getUser().getName())).size();
    }

    private Account account(AccountRole role) {
        return accounts.save(new Account("Nguyễn An", UUID.randomUUID() + "@example.com",
                "hash", role, AccountAccessStatus.ACTIVE, false));
    }

    private String bearer(Account account) {
        return "Bearer " + tokens.issue(account).accessToken();
    }
}

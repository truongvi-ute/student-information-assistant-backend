package vn.hcmute.edu.sia.service;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import tools.jackson.databind.ObjectMapper;

import vn.hcmute.edu.sia.dto.request.CreateAdvisorRequest;
import vn.hcmute.edu.sia.dto.response.LoginResponse;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.Cohort;
import vn.hcmute.edu.sia.entity.Department;
import vn.hcmute.edu.sia.entity.EducationSystem;
import vn.hcmute.edu.sia.entity.Major;
import vn.hcmute.edu.sia.entity.StudentProfile;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.AdvisorProfileRepository;
import vn.hcmute.edu.sia.repository.AuditLogRepository;
import vn.hcmute.edu.sia.repository.DepartmentRepository;
import vn.hcmute.edu.sia.security.ChatSessionRegistry;
import vn.hcmute.edu.sia.security.JwtService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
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
class AdminUserIntegrationTest {

    private static final String USERS = "/api/admin/users";

    @DynamicPropertySource
    static void registerPostgresTestSchema(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestSchemaExtension::getSchemaUrl);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.username", PostgresTestSchemaExtension::getUsername);
        registry.add("spring.datasource.password", PostgresTestSchemaExtension::getPassword);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private EntityManager entityManager;
    @Autowired private AccountRepository accounts;
    @Autowired private AdvisorProfileRepository profiles;
    @Autowired private DepartmentRepository departments;
    @Autowired private AdminUserService users;
    @MockitoSpyBean private AuditLogRepository auditLogs;
    @MockitoSpyBean private ChatSessionRegistry chatSessions;
    @MockitoSpyBean private RefreshTokenService tokens;
    @Autowired private JwtService jwt;
    @Autowired private PasswordEncoder encoder;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate transaction;
    @Value("${local.server.port}") private int port;

    private MockMvc mvc;
    private Account admin;
    private Department department;
    private String authorization;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        admin = createAccount(AccountRole.ADMIN);
        authorization = bearer(admin);
        department = departments.save(new Department("Phòng " + UUID.randomUUID()));
    }

    @Test
    void studentsAndAdvisorsCannotManageOtherUsers() throws Exception {
        mvc.perform(get(USERS)).andExpect(status().isUnauthorized());
        Account student = createAccount(AccountRole.STUDENT);
        Account advisor = createAccount(AccountRole.ADVISOR);
        for (Account actor : List.of(student, advisor)) {
            Account target = actor == student ? advisor : student;
            String token = bearer(actor);
            mvc.perform(get(USERS).header("Authorization", token)).andExpect(status().isForbidden());
            mvc.perform(get(USERS + "/{id}", target.getId()).header("Authorization", token))
                    .andExpect(status().isForbidden());
            mvc.perform(post(USERS + "/advisors").header("Authorization", token)
                    .contentType("application/json").content(advisorBody("invalid-role@example.com")))
                    .andExpect(status().isForbidden());
            mvc.perform(patch(USERS + "/{id}/status", target.getId()).header("Authorization", token)
                    .contentType("application/json").content("{\"status\":\"BLOCKED\"}"))
                    .andExpect(status().isForbidden());
            assertThat(accounts.findById(target.getId()).orElseThrow().isActive()).isTrue();
        }
    }

    @Test
    void adminCannotManageSelfOrAnotherAdmin() throws Exception {
        for (Account target : List.of(admin, createAccount(AccountRole.ADMIN))) {
            mvc.perform(get(USERS + "/{id}", target.getId()).header("Authorization", authorization))
                    .andExpect(status().isForbidden());
            updateStatus(target, "BLOCKED", 403);
            updateStatus(target, "ACTIVE", 403);
            mvc.perform(patch(USERS + "/{id}/status", target.getId()).header("Authorization", authorization)
                            .param("retryRevocation", "true")
                            .contentType("application/json").content("{\"status\":\"BLOCKED\"}"))
                    .andExpect(status().isForbidden());
            assertThat(accounts.findById(target.getId()).orElseThrow().isActive()).isTrue();
            assertThat(auditCount(target, "BLOCK_USER")).isZero();
        }
        mvc.perform(get(USERS + "/{id}", UUID.randomUUID()).header("Authorization", authorization))
                .andExpect(status().isNotFound());
    }

    @Test
    void adminCanReadStudentProfileAndChangeStatusWithoutChangingAcademicData() throws Exception {
        Account student = createAccount(AccountRole.STUDENT);
        transaction.executeWithoutResult(tx -> {
            Major major = new Major("Công nghệ thông tin");
            EducationSystem system = new EducationSystem("Chính quy");
            Cohort cohort = new Cohort("K23");
            entityManager.persist(major);
            entityManager.persist(system);
            entityManager.persist(cohort);
            entityManager.persist(new StudentProfile(student, major, system, cohort, null));
        });
        updateStatus(student, "BLOCKED", 200);
        mvc.perform(get(USERS + "/{id}", student.getId()).header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BLOCKED"))
                .andExpect(jsonPath("$.majorName").value("Công nghệ thông tin"))
                .andExpect(jsonPath("$.educationSystemName").value("Chính quy"))
                .andExpect(jsonPath("$.cohortName").value("K23"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
        updateStatus(student, "ACTIVE", 200);
    }

    @Test
    void searchFiltersBeforeCountingAndPaging() throws Exception {
        Account student = createAccount(AccountRole.STUDENT);
        mvc.perform(get(USERS).header("Authorization", authorization)
                        .param("keyword", student.getEmail().toUpperCase()).param("role", "STUDENT")
                        .param("status", "ACTIVE").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value(student.getId().toString()))
                .andExpect(jsonPath("$.content[0].passwordHash").doesNotExist())
                .andExpect(jsonPath("$.page.totalElements").value(1));
        mvc.perform(get(USERS).header("Authorization", authorization).param("keyword", admin.getEmail()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.page.totalElements").value(0));
        mvc.perform(get(USERS).header("Authorization", authorization).param("keyword", "NGUYỄN")
                        .param("page", "0").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].fullName").value("Nguyễn An"));
        mvc.perform(get(USERS).header("Authorization", authorization).param("size", "0"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(USERS).header("Authorization", authorization).param("role", "ADMIN"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createsAdvisorWithActiveDepartmentAndRequiresPasswordChange() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        mvc.perform(get("/api/chat/departments").header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id").value(hasItem(department.getId().toString())));
        mvc.perform(post(USERS + "/advisors").header("Authorization", authorization)
                        .contentType("application/json").content(advisorBody(" " + email.toUpperCase() + " ")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.role").value("ADVISOR"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.departmentName").value(department.getName()))
                .andExpect(jsonPath("$.mustChangePassword").value(true))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.initialPassword").doesNotExist());
        Account advisor = accounts.findByEmail(email).orElseThrow();
        assertThat(encoder.matches("Demo1234", advisor.getPasswordHash())).isTrue();
        assertThat(profiles.existsByAccount_Id(advisor.getId())).isTrue();
        assertThat(auditCount(advisor, "CREATE_ADVISOR")).isOne();
        mvc.perform(get(USERS + "/{id}", advisor.getId()).header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.departmentName").value(department.getName()))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
        String token = login(email, "Demo1234", true);
        mvc.perform(get("/api/users/me").header("Authorization", token)).andExpect(status().isOk());
        mvc.perform(get("/api/chat/departments").header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/change-password").header("Authorization", token)
                        .contentType("application/json").content("""
                        {"currentPassword":"Demo1234","newPassword":"Changed123","confirmPassword":"Changed123"}
                        """)).andExpect(status().isOk());
        String newToken = login(email, "Changed123", false);
        mvc.perform(get("/api/chat/departments").header("Authorization", newToken))
                .andExpect(status().isOk());
    }

    @Test
    void checksUtf8BytesBeforeEncodingTemporaryPassword() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        mvc.perform(post(USERS + "/advisors").header("Authorization", authorization)
                        .contentType("application/json").content(advisorBody(email).replace("Demo1234", "Đ".repeat(36) + "1")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Password must not exceed 72 UTF-8 bytes."));
        assertThat(accounts.existsByEmail(email)).isFalse();

        String password = "Đ".repeat(35) + "12";
        createAdvisor(advisorBody(email).replace("Demo1234", password), 201);
        login(email, password, true);
    }

    @Test
    void rejectsInvalidInputAndExistingEmail() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        createAdvisor(advisorBody(admin.getEmail()), 409);
        createAdvisor(advisorBody(email).replace("Demo1234", "abc"), 400);
        createAdvisor(advisorBody(email).replace("Demo1234", "a1" + "a".repeat(71)), 400);
        createAdvisor(advisorBody(email).replace("Demo1234", "ộ".repeat(30) + "1"), 400);
        createAdvisor(advisorBody(email).replace("{", "{\"phoneNumber\":\"123\","), 400);
        createAdvisor(advisorBody(email).replace(department.getId().toString(), UUID.randomUUID().toString()), 400);
        department.deactivate();
        departments.save(department);
        createAdvisor(advisorBody(email), 400);
        assertThat(accounts.existsByEmail(email)).isFalse();
    }

    @Test
    void auditFailureRollsBackCreationAndStatusChange() {
        String email = UUID.randomUUID() + "@example.com";
        CreateAdvisorRequest request = new CreateAdvisorRequest(
                "Tư vấn viên", email, department.getId(), "Demo1234", null, null);
        UUID missingActor = UUID.randomUUID();
        assertThatThrownBy(() -> users.createAdvisor(missingActor, request))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(accounts.existsByEmail(email)).isFalse();
        Account student = createAccount(AccountRole.STUDENT);
        assertThatThrownBy(() -> users.updateStatus(missingActor, student.getId(), AccountAccessStatus.BLOCKED))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(accounts.findById(student.getId()).orElseThrow().isActive()).isTrue();
    }

    @Test
    void concurrentCreationStoresOnlyOneAdvisor() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        CyclicBarrier start = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> createAtBarrier(start, email));
            var second = executor.submit(() -> createAtBarrier(start, email.toUpperCase()));
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(201, 409);
        }
        Account advisor = accounts.findByEmail(email).orElseThrow();
        assertThat(profiles.existsByAccount_Id(advisor.getId())).isTrue();
        assertThat(auditCount(advisor, "CREATE_ADVISOR")).isOne();
    }

    @Test
    void blockClosesEveryChatSessionAndRevokesTokensEvenAfterUnblocking() throws Exception {
        Account student = createAccount(AccountRole.STUDENT);
        Account other = createAccount(AccountRole.ADVISOR);
        var first = tokens.issue(student);
        var second = tokens.issue(student);
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.start();
        try {
            var firstClosed = new CompletableFuture<Void>();
            var secondClosed = new CompletableFuture<Void>();
            StompSession firstTab = connect(client, student, firstClosed);
            StompSession secondTab = connect(client, student, secondClosed);
            StompSession unaffected = connect(client, other, new CompletableFuture<>());

            updateStatus(student, "BLOCKED", 200);
            firstClosed.get(5, TimeUnit.SECONDS);
            secondClosed.get(5, TimeUnit.SECONDS);
            assertThat(firstTab.isConnected()).isFalse();
            assertThat(secondTab.isConnected()).isFalse();
            assertThat(unaffected.isConnected()).isTrue();
            unaffected.disconnect();
            mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + first.accessToken()))
                    .andExpect(status().isUnauthorized());
            updateStatus(student, "BLOCKED", 200);
            assertThat(auditCount(student, "BLOCK_USER")).isOne();
            assertThatThrownBy(() -> tokens.refresh(first.refreshToken())).isInstanceOf(ResponseStatusException.class);
            updateStatus(student, "ACTIVE", 200);
            assertThat(auditCount(student, "UNBLOCK_USER")).isOne();
            assertThatThrownBy(() -> tokens.refresh(second.refreshToken())).isInstanceOf(ResponseStatusException.class);
            assertThat(accounts.findById(student.getId()).orElseThrow().isActive()).isTrue();
        } finally {
            client.stop();
        }
    }

    @Test
    void delayedBlockCleanupPreservesSessionsCreatedAfterUnblock() throws Exception {
        Account student = createAccount(AccountRole.STUDENT);
        UUID id = student.getId();
        var committed = new CompletableFuture<Void>();
        var resume = new CompletableFuture<Void>();

        // Tạm dừng ngay sau khi ghi BLOCKED để luồng khác mở khóa và tạo phiên mới.
        doAnswer(call -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    committed.complete(null);
                    resume.orTimeout(15, TimeUnit.SECONDS).join();
                }
            });
            return call.callRealMethod();
        }).when(auditLogs).logAccountAction(admin.getId(), "BLOCK_USER", id);

        var block = CompletableFuture.supplyAsync(() ->
                users.updateStatus(admin.getId(), id, AccountAccessStatus.BLOCKED));
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.start();
        try {
            committed.get(10, TimeUnit.SECONDS);
            assertThat(accounts.findById(id).orElseThrow().isActive()).isFalse();
            updateStatus(student, "ACTIVE", 200);
            var newTokens = tokens.issue(accounts.findById(id).orElseThrow());
            StompSession newTab = connect(client, student, new CompletableFuture<>());

            resume.complete(null);
            assertThat(block.get(10, TimeUnit.SECONDS).status()).isEqualTo(AccountAccessStatus.ACTIVE);
            assertThat(tokens.refresh(newTokens.refreshToken()).accessToken()).isNotBlank();
            assertThat(newTab.isConnected()).isTrue();
            newTab.disconnect();
            assertThat(auditCount(student, "BLOCK_USER")).isOne();
            assertThat(auditCount(student, "UNBLOCK_USER")).isOne();
        } finally {
            resume.complete(null);
            client.stop();
        }
    }

    @Test
    void concurrentRefreshCannotLeaveUsableTokensAfterBlock() throws Exception {
        Account student = createAccount(AccountRole.STUDENT);
        var issued = tokens.issue(student);
        CyclicBarrier start = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var refresh = executor.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                try {
                    return tokens.refresh(issued.refreshToken());
                } catch (ResponseStatusException exception) {
                    assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    return null;
                }
            });
            var block = executor.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return users.updateStatus(admin.getId(), student.getId(), AccountAccessStatus.BLOCKED);
            });
            assertThat(block.get().status()).isEqualTo(AccountAccessStatus.BLOCKED);
            var rotated = refresh.get();
            String lastToken = rotated == null ? issued.refreshToken() : rotated.refreshToken();
            assertThatThrownBy(() -> tokens.refresh(lastToken)).isInstanceOf(ResponseStatusException.class);
            updateStatus(student, "ACTIVE", 200);
            assertThatThrownBy(() -> tokens.refresh(lastToken)).isInstanceOf(ResponseStatusException.class);
        }
    }

    @Test
    void socketFailureStillRevokesRefreshTokensAndAllowsRetry() throws Exception {
        Account advisor = createAccount(AccountRole.ADVISOR);
        UUID id = advisor.getId();
        doReturn(false).doCallRealMethod().when(chatSessions).closeAll(id);

        updateStatus(advisor, "BLOCKED", 503);
        assertThat(accounts.findById(id).orElseThrow().isActive()).isFalse();
        verify(tokens).revokeAll(id);
        mvc.perform(patch(USERS + "/{id}/status", id).header("Authorization", authorization)
                        .param("retryRevocation", "true")
                        .contentType("application/json").content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch(USERS + "/{id}/status", id).header("Authorization", authorization)
                        .param("retryRevocation", "true")
                        .contentType("application/json").content("{\"status\":\"BLOCKED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BLOCKED"));
        verify(chatSessions, times(2)).closeAll(id);
        verify(tokens, times(2)).revokeAll(id);
        assertThat(auditCount(advisor, "BLOCK_USER")).isOne();
        updateStatus(advisor, "ACTIVE", 200);
        assertThat(accounts.findById(id).orElseThrow().isActive()).isTrue();
    }

    @Test
    void retryRevocationDoesNotBlockAnAccountThatWasReopened() throws Exception {
        Account advisor = createAccount(AccountRole.ADVISOR);
        updateStatus(advisor, "BLOCKED", 200);
        updateStatus(advisor, "ACTIVE", 200);
        var newTokens = tokens.issue(accounts.findById(advisor.getId()).orElseThrow());

        mvc.perform(patch(USERS + "/{id}/status", advisor.getId()).header("Authorization", authorization)
                        .param("retryRevocation", "true")
                        .contentType("application/json").content("{\"status\":\"BLOCKED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        assertThat(tokens.refresh(newTokens.refreshToken()).accessToken()).isNotBlank();
        assertThat(auditCount(advisor, "BLOCK_USER")).isOne();
    }

    @Test
    void redisFailureKeepsAccountBlockedUntilRevocationSucceeds() throws Exception {
        Account advisor = createAccount(AccountRole.ADVISOR);
        var previous = tokens.issue(advisor);
        doThrow(new DataAccessResourceFailureException("Redis unavailable"))
                .doThrow(new DataAccessResourceFailureException("Redis unavailable"))
                .doCallRealMethod().when(tokens).revokeAll(advisor.getId());

        updateStatus(advisor, "BLOCKED", 503);
        assertThat(accounts.findById(advisor.getId()).orElseThrow().isActive()).isFalse();
        updateStatus(advisor, "ACTIVE", 503);
        assertThat(accounts.findById(advisor.getId()).orElseThrow().isActive()).isFalse();
        assertThat(auditCount(advisor, "UNBLOCK_USER")).isZero();
        updateStatus(advisor, "ACTIVE", 200);
        assertThatThrownBy(() -> tokens.refresh(previous.refreshToken())).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void passwordChangeStartedBeforeBlockCannotRestoreActiveStatus() {
        Account student = createAccount(AccountRole.STUDENT);
        transaction.executeWithoutResult(status -> {
            Account stale = accounts.findById(student.getId()).orElseThrow();
            CompletableFuture.runAsync(() ->
                    users.updateStatus(admin.getId(), student.getId(), AccountAccessStatus.BLOCKED)
            ).orTimeout(10, TimeUnit.SECONDS).join();
            stale.resetPassword("changed-hash");
        });
        Account saved = accounts.findById(student.getId()).orElseThrow();
        assertThat(saved.getPasswordHash()).isEqualTo("changed-hash");
        assertThat(saved.isActive()).isFalse();
    }

    private StompSession connect(WebSocketStompClient client, Account account,
                                 CompletableFuture<Void> closed) throws Exception {
        StompHeaders headers = new StompHeaders();
        headers.set("Authorization", bearer(account));
        String url = "ws://localhost:" + port + "/chat-websocket/websocket";
        return client.connectAsync(url, new WebSocketHttpHeaders(), headers, new StompSessionHandlerAdapter() {
            @Override
            public void handleTransportError(StompSession session, Throwable exception) {
                closed.complete(null);
            }
        }).get(5, TimeUnit.SECONDS);
    }

    private int createAtBarrier(CyclicBarrier start, String email) throws Exception {
        start.await(10, TimeUnit.SECONDS);
        return mvc.perform(post(USERS + "/advisors").header("Authorization", authorization)
                        .contentType("application/json").content(advisorBody(email)))
                .andReturn().getResponse().getStatus();
    }

    private void createAdvisor(String body, int expectedStatus) throws Exception {
        mvc.perform(post(USERS + "/advisors").header("Authorization", authorization)
                        .contentType("application/json").content(body))
                .andExpect(status().is(expectedStatus));
    }

    private String advisorBody(String email) {
        return """
                {"fullName":"Tư vấn viên","email":"%s","departmentId":"%s","initialPassword":"Demo1234"}
                """.formatted(email, department.getId());
    }

    private Account createAccount(AccountRole role) {
        return accounts.save(new Account("Nguyễn An", UUID.randomUUID() + "@example.com",
                "test", role, AccountAccessStatus.ACTIVE, false));
    }

    private String login(String email, String password, boolean mustChangePassword) throws Exception {
        String response = mvc.perform(post("/api/auth/login").header("Origin", "http://localhost:3000")
                        .contentType("application/json").content("""
                        {"email":"%s","password":"%s"}
                        """.formatted(email, password)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mustChangePassword").value(mustChangePassword))
                .andReturn().getResponse().getContentAsString();
        return "Bearer " + objectMapper.readValue(response, LoginResponse.class).accessToken();
    }

    private String bearer(Account account) {
        return "Bearer " + jwt.generateAccessToken(account);
    }

    private void updateStatus(Account account, String status, int expected) throws Exception {
        mvc.perform(patch(USERS + "/{id}/status", account.getId()).header("Authorization", authorization)
                        .contentType("application/json").content("{\"status\":\"" + status + "\"}"))
                .andExpect(status().is(expected));
    }

    private int auditCount(Account target, String action) {
        return jdbc.queryForObject("""
                select count(*) from audit_logs
                where actor_user_id = ? and action = ? and entity_type = 'ACCOUNT' and entity_id = ?
                """, Integer.class, admin.getId(), action, target.getId());
    }
}

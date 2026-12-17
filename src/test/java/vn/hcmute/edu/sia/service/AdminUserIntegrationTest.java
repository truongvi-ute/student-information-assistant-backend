package vn.hcmute.edu.sia.service;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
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

import vn.hcmute.edu.sia.dto.request.ChangePasswordRequest;
import vn.hcmute.edu.sia.dto.request.CreateAdvisorRequest;
import vn.hcmute.edu.sia.dto.request.LoginRequest;
import vn.hcmute.edu.sia.dto.request.ResetPasswordRequest;
import vn.hcmute.edu.sia.dto.request.VerifyForgotPasswordOtpRequest;
import vn.hcmute.edu.sia.dto.response.CreateAdvisorResponse;
import vn.hcmute.edu.sia.dto.response.LoginResponse;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.Cohort;
import vn.hcmute.edu.sia.entity.Department;
import vn.hcmute.edu.sia.entity.EducationSystem;
import vn.hcmute.edu.sia.entity.Major;
import vn.hcmute.edu.sia.entity.StudentProfile;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.OtpPurpose;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.AdvisorProfileRepository;
import vn.hcmute.edu.sia.repository.DepartmentRepository;
import vn.hcmute.edu.sia.security.ChatSessionRegistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
    @MockitoSpyBean private AdvisorProfileRepository profiles;
    @Autowired private DepartmentRepository departments;
    @MockitoSpyBean private AdminUserService users;
    @MockitoSpyBean private ChatSessionRegistry chatSessions;
    @MockitoSpyBean private RefreshTokenService tokens;
    @Autowired private LoginService loginService;
    @Autowired private ChangePasswordService changePasswords;
    @Autowired private ForgotPasswordService forgotPasswords;
    @Autowired private OtpService otpService;
    @Autowired private PasswordEncoder encoder;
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
        mvc.perform(post(USERS + "/advisors")
                        .contentType("application/json").content(advisorBody("guest@example.com")))
                .andExpect(status().isUnauthorized());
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
        String response = mvc.perform(post(USERS + "/advisors").header("Authorization", authorization)
                        .contentType("application/json").content(advisorBody(" " + email.toUpperCase() + " ")))
                .andExpect(status().isCreated())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.fullName").value("Tư vấn viên"))
                .andExpect(jsonPath("$.initialPassword").isNotEmpty())
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        CreateAdvisorResponse created = objectMapper.readValue(response, CreateAdvisorResponse.class);
        String password = created.initialPassword();
        assertThat(created.toString()).doesNotContain(password);
        Account advisor = accounts.findByEmail(email).orElseThrow();
        assertThat(created.id()).isEqualTo(advisor.getId());
        assertThat(encoder.matches(password, advisor.getPasswordHash())).isTrue();
        assertThat(profiles.existsByAccount_Id(advisor.getId())).isTrue();
        mvc.perform(get(USERS + "/{id}", advisor.getId()).header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADVISOR"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.departmentName").value(department.getName()))
                .andExpect(jsonPath("$.mustChangePassword").value(true))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.initialPassword").doesNotExist());
        String token = login(email, password, true);
        String secondToken = login(email, password, true);
        mvc.perform(get("/api/users/me").header("Authorization", token)).andExpect(status().isOk());
        mvc.perform(get("/api/chat/departments").header("Authorization", token)).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/change-password").header("Authorization", token)
                        .contentType("application/json").content("""
                        {"currentPassword":"%s","newPassword":"Changed123","confirmPassword":"Changed123"}
                        """.formatted(password))).andExpect(status().isOk());
        mvc.perform(get("/api/users/me").header("Authorization", token)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/users/me").header("Authorization", secondToken)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").header("Origin", "http://localhost:3000")
                        .contentType("application/json").content("""
                        {"email":"%s","password":"%s"}
                        """.formatted(email, password)))
                .andExpect(status().isUnauthorized());
        String newToken = login(email, "Changed123", false);
        mvc.perform(get("/api/chat/departments").header("Authorization", newToken))
                .andExpect(status().isOk());
    }

    @Test
    void ignoresInitialPasswordSuppliedByLegacyClient() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        String body = advisorBody(email).replace("{", "{\"initialPassword\":\"Demo1234\",");
        createAdvisor(body, 201);
        Account advisor = accounts.findByEmail(email).orElseThrow();
        assertThat(encoder.matches("Demo1234", advisor.getPasswordHash())).isFalse();
    }

    @Test
    void doesNotExposeCredentialsWhenListingOrBlockingAdvisor() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        createAdvisor(advisorBody(email), 201);
        Account advisor = accounts.findByEmail(email).orElseThrow();
        mvc.perform(get(USERS).header("Authorization", authorization).param("keyword", email))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].email").value(email))
                .andExpect(jsonPath("$.content[0].initialPassword").doesNotExist())
                .andExpect(jsonPath("$.content[0].passwordHash").doesNotExist());
        updateStatus(advisor, "BLOCKED", 200);
    }

    @Test
    void rejectsInvalidInputAndExistingEmail() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        createAdvisor(advisorBody(admin.getEmail()), 409);
        createAdvisor(advisorBody("invalid-email"), 400);
        createAdvisor(advisorBody(email).replace("Tư vấn viên", " "), 400);
        createAdvisor(advisorBody(email).replace("Tư vấn viên", "a".repeat(151)), 400);
        createAdvisor(advisorBody(email).replace("{", "{\"phoneNumber\":\"123\","), 400);
        createAdvisor(advisorBody(email).replace(department.getId().toString(), UUID.randomUUID().toString()), 400);
        department.deactivate();
        departments.save(department);
        createAdvisor(advisorBody(email), 400);
        assertThat(accounts.existsByEmail(email)).isFalse();
    }

    @Test
    void profileFailureRollsBackAdvisorCreation() {
        String email = UUID.randomUUID() + "@example.com";
        CreateAdvisorRequest request = new CreateAdvisorRequest(
                "Tư vấn viên", email, department.getId(), null, null);
        doThrow(new DataIntegrityViolationException("Could not save advisor profile")).when(profiles).save(any());

        assertThatThrownBy(() -> users.createAdvisor(request))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessage("Could not save advisor profile");
        assertThat(accounts.existsByEmail(email)).isFalse();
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
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void passwordChangeOrResetRevokesBothSessionsAndClosesChat(boolean reset) throws Exception {
        Account student = createStudentWithPassword();
        var first = tokens.issue(student);
        var second = tokens.issue(student);
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.start();
        try {
            var closed = new CompletableFuture<Void>();
            StompSession chat = connect(client, student, closed);
            if (reset) {
                var request = resetRequest(student);
                mvc.perform(post("/api/auth/reset-password").contentType("application/json")
                                .content(objectMapper.writeValueAsString(request)))
                        .andExpect(status().isOk());
            } else {
                mvc.perform(post("/api/auth/change-password").header("Authorization", "Bearer " + first.accessToken())
                                .contentType("application/json").content("""
                                {"currentPassword":"Demo1234","newPassword":"Changed123","confirmPassword":"Changed123"}
                                """)).andExpect(status().isOk());
            }

            closed.get(5, TimeUnit.SECONDS);
            assertThat(chat.isConnected()).isFalse();
            for (var session : List.of(first, second)) {
                mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + session.accessToken()))
                        .andExpect(status().isUnauthorized());
                assertThatThrownBy(() -> tokens.refresh(session.refreshToken())).isInstanceOf(ResponseStatusException.class);
            }
            mvc.perform(get("/api/users/me").header("Authorization", authorization)).andExpect(status().isOk());
            login(student.getEmail(), "Changed123", false);
        } finally {
            client.stop();
        }
    }

    private void updatePassword(Account student, boolean reset) {
        if (reset) {
            forgotPasswords.resetPassword(resetRequest(student));
        } else {
            changePasswords.changePassword(student.getId(),
                    new ChangePasswordRequest("Demo1234", "Changed123", "Changed123"));
        }
    }

    private Account createStudentWithPassword() {
        return accounts.save(new Account("Student", UUID.randomUUID() + "@example.com",
                encoder.encode("Demo1234"), AccountRole.STUDENT, AccountAccessStatus.ACTIVE, false));
    }

    private ResetPasswordRequest resetRequest(Account student) {
        String email = student.getEmail();
        String otp = otpService.issueOtp(email, OtpPurpose.FORGOT_PASSWORD).code();
        var verified = forgotPasswords.verifyForgotPasswordOtp(new VerifyForgotPasswordOtpRequest(email, otp));
        return new ResetPasswordRequest(verified.resetToken(), "Changed123", "Changed123");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void passwordRollbackKeepsExistingSessions(boolean reset) throws Exception {
        Account student = createStudentWithPassword();
        var first = tokens.issue(student);
        var second = tokens.issue(student);
        var closed = new CompletableFuture<Void>();
        var client = new WebSocketStompClient(new StandardWebSocketClient());
        client.start();
        try {
            var chat = connect(client, "Bearer " + first.accessToken(), closed);
            transaction.executeWithoutResult(status -> {
                updatePassword(student, reset);
                entityManager.flush();
                status.setRollbackOnly();
            });
            assertStillConnected(chat, closed);
        } finally {
            client.stop();
        }

        assertThat(accounts.findById(student.getId()).orElseThrow().getPasswordHash())
                .isEqualTo(student.getPasswordHash());
        for (var session : List.of(first, second)) {
            mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + session.accessToken()))
                    .andExpect(status().isOk());
            assertThat(tokens.refresh(session.refreshToken()).accessToken()).isNotBlank();
        }
    }

    @Test
    void logoutClosesOnlyTabsOfTheSameSession() throws Exception {
        Account student = createStudentWithPassword();
        var first = tokens.issue(student);
        var other = tokens.issue(student);
        var firstClosed = new CompletableFuture<Void>();
        var secondClosed = new CompletableFuture<Void>();
        var otherClosed = new CompletableFuture<Void>();
        var client = new WebSocketStompClient(new StandardWebSocketClient());
        client.start();
        try {
            connect(client, "Bearer " + first.accessToken(), firstClosed);
            var rotated = tokens.refresh(first.refreshToken());
            connect(client, "Bearer " + rotated.accessToken(), secondClosed);
            var independent = connect(client, "Bearer " + other.accessToken(), otherClosed);

            mvc.perform(post("/api/auth/logout").header("Origin", "http://localhost:3000")
                            .cookie(new Cookie("refresh_token", rotated.refreshToken())))
                    .andExpect(status().isNoContent());
            mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + first.accessToken()))
                    .andExpect(status().isUnauthorized());
            CompletableFuture.allOf(firstClosed, secondClosed).get(5, TimeUnit.SECONDS);
            assertThat(tokens.refresh(other.refreshToken()).accessToken()).isNotBlank();
            assertStillConnected(independent, otherClosed);
        } finally {
            client.stop();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void delayedPasswordCleanupPreservesNewLogin(boolean reset) throws Exception {
        Account student = createStudentWithPassword();
        var committed = new CompletableFuture<Void>();
        var resume = new CompletableFuture<Void>();
        var oldClosed = new CompletableFuture<Void>();
        var newClosed = new CompletableFuture<Void>();
        var client = new WebSocketStompClient(new StandardWebSocketClient());
        client.start();
        try {
            connect(client, student, oldClosed);
            var change = CompletableFuture.runAsync(() -> transaction.executeWithoutResult(status -> {
                // Cho phiên mới đăng nhập sau commit, trước khi đóng các kết nối cũ.
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        committed.complete(null);
                        resume.orTimeout(15, TimeUnit.SECONDS).join();
                    }
                });
                updatePassword(student, reset);
            }));
            committed.get(10, TimeUnit.SECONDS);
            String freshToken = login(student.getEmail(), "Changed123", false);
            var fresh = connect(client, freshToken, newClosed);
            resume.complete(null);
            change.get(10, TimeUnit.SECONDS);
            oldClosed.get(5, TimeUnit.SECONDS);
            mvc.perform(get("/api/users/me").header("Authorization", freshToken)).andExpect(status().isOk());
            assertStillConnected(fresh, newClosed);
        } finally {
            resume.complete(null);
            client.stop();
        }
    }

    @Test
    void chatOpenedDuringPasswordChangeClosesOnCommit() throws Exception {
        Account student = createStudentWithPassword();
        var closed = new CompletableFuture<Void>();
        var client = new WebSocketStompClient(new StandardWebSocketClient());
        client.start();
        try {
            var chat = transaction.execute(status -> {
                updatePassword(student, false);
                entityManager.flush();
                try {
                    return connect(client, student, closed);
                } catch (Exception exception) {
                    throw new AssertionError("Expected an active session before commit", exception);
                }
            });

            closed.get(5, TimeUnit.SECONDS);
            assertThat(chat.isConnected()).isFalse();
        } finally {
            client.stop();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void simultaneousLoginAndRefreshCannotKeepOldSessions(boolean reset) throws Exception {
        Account student = createStudentWithPassword();
        var existing = tokens.issue(student);
        var sessions = transaction.execute(status -> {
            updatePassword(student, reset);
            // Hai luồng khác vẫn thấy mật khẩu cũ cho đến khi giao dịch được commit.
            entityManager.flush();
            var login = CompletableFuture.supplyAsync(() ->
                    loginService.login(new LoginRequest(student.getEmail(), "Demo1234")).tokens());
            var refresh = CompletableFuture.supplyAsync(() -> tokens.refresh(existing.refreshToken()));
            return List.of(login.orTimeout(10, TimeUnit.SECONDS).join(), refresh.orTimeout(10, TimeUnit.SECONDS).join());
        });

        for (var session : sessions) {
            mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + session.accessToken()))
                    .andExpect(status().isUnauthorized());
            assertThatThrownBy(() -> tokens.refresh(session.refreshToken())).isInstanceOf(ResponseStatusException.class);
        }
        login(student.getEmail(), "Changed123", false);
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
            assertThat(accounts.findById(student.getId()).orElseThrow().isActive()).isFalse();
            assertThatThrownBy(() -> tokens.refresh(first.refreshToken())).isInstanceOf(ResponseStatusException.class);
            updateStatus(student, "ACTIVE", 200);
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
            committed.complete(null);
            resume.orTimeout(15, TimeUnit.SECONDS).join();
            return call.callRealMethod();
        }).when(users).revokeBlockedSessions(id);

        var block = CompletableFuture.supplyAsync(() ->
                users.updateStatus(id, AccountAccessStatus.BLOCKED));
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
                return users.updateStatus(student.getId(), AccountAccessStatus.BLOCKED);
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
        updateStatus(advisor, "ACTIVE", 200);
        assertThatThrownBy(() -> tokens.refresh(previous.refreshToken())).isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void passwordChangeStartedBeforeBlockCannotRestoreActiveStatus() {
        Account student = createAccount(AccountRole.STUDENT);
        transaction.executeWithoutResult(status -> {
            Account stale = accounts.findById(student.getId()).orElseThrow();
            CompletableFuture.runAsync(() ->
                    users.updateStatus(student.getId(), AccountAccessStatus.BLOCKED)
            ).orTimeout(10, TimeUnit.SECONDS).join();
            stale.resetPassword("changed-hash");
        });
        Account saved = accounts.findById(student.getId()).orElseThrow();
        assertThat(saved.getPasswordHash()).isEqualTo("changed-hash");
        assertThat(saved.isActive()).isFalse();
    }

    private void assertStillConnected(StompSession chat, CompletableFuture<Void> closed) {
        assertThatThrownBy(() -> closed.get(500, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
        assertThat(chat.isConnected()).isTrue();
    }

    private StompSession connect(WebSocketStompClient client, Account account,
                                 CompletableFuture<Void> closed) throws Exception {
        return connect(client, bearer(account), closed);
    }

    private StompSession connect(WebSocketStompClient client, String authorization,
                                 CompletableFuture<Void> closed) throws Exception {
        StompHeaders headers = new StompHeaders();
        headers.set("Authorization", authorization);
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
        return createAdvisor(advisorBody(email));
    }

    private void createAdvisor(String body, int expectedStatus) throws Exception {
        assertThat(createAdvisor(body)).isEqualTo(expectedStatus);
    }

    private int createAdvisor(String body) throws Exception {
        var result = mvc.perform(post(USERS + "/advisors").header("Authorization", authorization)
                        .contentType("application/json").content(body))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
        int status = result.andReturn().getResponse().getStatus();
        if (status == 201) {
            result.andExpect(jsonPath("$.initialPassword").isNotEmpty());
        } else {
            result.andExpect(jsonPath("$.initialPassword").doesNotExist());
        }
        return status;
    }

    private String advisorBody(String email) {
        return """
                {"fullName":"Tư vấn viên","email":"%s","departmentId":"%s"}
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
        return "Bearer " + tokens.issue(account).accessToken();
    }

    private void updateStatus(Account account, String status, int expected) throws Exception {
        mvc.perform(patch(USERS + "/{id}/status", account.getId()).header("Authorization", authorization)
                        .contentType("application/json").content("{\"status\":\"" + status + "\"}"))
                .andExpect(status().is(expected))
                .andExpect(jsonPath("$.initialPassword").doesNotExist())
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }
}

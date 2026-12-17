package vn.hcmute.edu.sia.service;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import vn.hcmute.edu.sia.dto.request.CatalogNameRequest;
import vn.hcmute.edu.sia.dto.request.RegisterRequest;
import vn.hcmute.edu.sia.dto.response.AdminCatalogResponse;
import vn.hcmute.edu.sia.dto.response.ChatContactResponse;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.AdvisorProfile;
import vn.hcmute.edu.sia.entity.Department;
import vn.hcmute.edu.sia.entity.StudentProfile;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.CatalogStatus;
import vn.hcmute.edu.sia.enums.CatalogType;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.AdvisorProfileRepository;
import vn.hcmute.edu.sia.repository.DepartmentRepository;
import vn.hcmute.edu.sia.repository.MajorRepository;
import vn.hcmute.edu.sia.repository.StudentProfileRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(PostgresTestSchemaExtension.class)
@SpringBootTest(properties = "spring.data.redis.database=14")
class AdminCatalogIntegrationTest {

    private static final String API = "/api/admin/catalogs/";

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestSchemaExtension::getSchemaUrl);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.username", PostgresTestSchemaExtension::getUsername);
        registry.add("spring.datasource.password", PostgresTestSchemaExtension::getPassword);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired private WebApplicationContext context;
    @Autowired private ObjectMapper json;
    @Autowired private AdminCatalogService catalogs;
    @Autowired private AdminUserService users;
    @Autowired private ChatService chat;
    @Autowired private RegisterService registration;
    @Autowired private RefreshTokenService tokens;
    @Autowired private AccountRepository accounts;
    @Autowired private MajorRepository majors;
    @Autowired private StudentProfileRepository students;
    @Autowired private AdvisorProfileRepository advisors;
    @Autowired private DepartmentRepository departments;
    @Autowired private TransactionTemplate transaction;
    @Autowired private JdbcTemplate jdbc;

    private MockMvc mvc;
    private String admin;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        admin = bearer(AccountRole.ADMIN);
    }

    @ParameterizedTest
    @EnumSource(CatalogType.class)
    void manageCatalogThroughApi(CatalogType type) throws Exception {
        String url = API + type;
        String name = "Đào tạo " + UUID.randomUUID();
        var response = mvc.perform(post(url).header("Authorization", admin).contentType("application/json")
                        .content(body("  " + name + " ")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.updatedAt").isNotEmpty()).andReturn().getResponse();
        var item = json.readValue(response.getContentAsByteArray(), AdminCatalogResponse.class);
        assertThat(item.name()).isEqualTo(name);

        String path = url + "/" + item.id();
        mvc.perform(put(path).header("Authorization", admin).contentType("application/json")
                        .content(body(name + " mới")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(item.id().toString()));
        mvc.perform(patch(path + "/status").header("Authorization", admin).contentType("application/json")
                        .content("{\"status\":\"INACTIVE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INACTIVE"));
        mvc.perform(get(url).header("Authorization", admin).param("keyword", name.toUpperCase())
                        .param("status", "INACTIVE").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content[0].name").value(name + " mới"))
                .andExpect(jsonPath("$.page.totalElements").value(1));
        mvc.perform(get(url).header("Authorization", admin).param("keyword", name).param("status", "ACTIVE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty());
        mvc.perform(post(url).header("Authorization", admin).contentType("application/json")
                        .content(body(name.toUpperCase() + " MỚI")))
                .andExpect(status().isConflict());
        mvc.perform(patch(path + "/status").header("Authorization", admin).contentType("application/json")
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        mvc.perform(delete(path).header("Authorization", admin)).andExpect(status().isNoContent());
        mvc.perform(delete(path).header("Authorization", admin)).andExpect(status().isNotFound());
    }

    @ParameterizedTest
    @EnumSource(CatalogType.class)
    void validatesNameAndRejectsDuplicateRename(CatalogType type) throws Exception {
        String url = API + type;
        String name = "Đ".repeat(type == CatalogType.COHORT ? 100 : 150);
        for (String invalid : List.of("  ", name + "a")) {
            mvc.perform(post(url).header("Authorization", admin).contentType("application/json").content(body(invalid)))
                    .andExpect(status().isBadRequest());
        }
        var item = catalogs.create(type, name);
        assertThat(catalogs.rename(type, item.id(), name.toLowerCase()).name()).isEqualTo(name.toLowerCase());
        var other = catalogs.create(type, "Khác");
        mvc.perform(put(url + "/" + other.id()).header("Authorization", admin).contentType("application/json")
                        .content(body(name)))
                .andExpect(status().isConflict());
        assertThat(catalogs.search(type, "Khác", null, 0, 10).getContent()).extracting(AdminCatalogResponse::id)
                .containsExactly(other.id());
    }

    @Test
    void validatesUnicodeSpacesAndControlCharactersOnCreateAndRename() throws Exception {
        String url = API + "MAJOR";
        String name = "Công nghệ phần mềm";
        String padded = "\u00a0" + name + "\u202f";
        mvc.perform(post(url).header("Authorization", admin).contentType("application/json").content(body(padded)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.name").value(name));
        assertThat(catalogs.search(CatalogType.MAJOR, padded, null, 0, 10).getTotalElements()).isOne();
        var other = catalogs.create(CatalogType.MAJOR, "Kỹ thuật máy tính");
        String path = url + "/" + other.id();
        for (String invalid : List.of("\u00a0 \u202f\u2007", "\u200b\ufeff", "\u0000", "Hệ\u0000 thống", "A\tB")) {
            for (var request : List.of(post(url), put(path))) {
                mvc.perform(request.header("Authorization", admin).contentType("application/json").content(body(invalid)))
                        .andExpect(status().isBadRequest());
            }
        }
        mvc.perform(put(path).header("Authorization", admin).contentType("application/json")
                        .content(body("\u2007" + name.toUpperCase())))
                .andExpect(status().isConflict());
        assertThat(majors.findById(other.id()).orElseThrow().getName()).isEqualTo(other.name());
    }

    @Test
    void rejectsNumericStatusWithoutChangingCatalogItem() throws Exception {
        var item = catalogs.create(CatalogType.MAJOR, "Kỹ thuật dữ liệu");
        String path = API + "MAJOR/" + item.id() + "/status";
        for (String value : List.of("1", "0", "\"1\"", "\"0\"", "\"active\"", "\"BLOCKED\"", "null")) {
            mvc.perform(patch(path).header("Authorization", admin).contentType("application/json")
                            .content("{\"status\":" + value + "}"))
                    .andExpect(status().isBadRequest());
        }
        assertThat(majors.findById(item.id()).orElseThrow().getStatus()).isEqualTo(CatalogStatus.ACTIVE);
    }

    @Test
    void rejectsUnsupportedGroupStatusAndPagination() throws Exception {
        mvc.perform(get(API + "OTHER").header("Authorization", admin)).andExpect(status().isBadRequest());
        mvc.perform(get(API + "MAJOR").header("Authorization", admin).param("status", "BLOCKED"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(API + "MAJOR").header("Authorization", admin).param("size", "0"))
                .andExpect(status().isBadRequest());
        mvc.perform(patch(API + "MAJOR/" + UUID.randomUUID() + "/status")
                        .header("Authorization", admin).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void onlyAdminCanManageCatalogs() throws Exception {
        String url = API + "MAJOR";
        String path = url + "/" + UUID.randomUUID();
        mvc.perform(get(url)).andExpect(status().isUnauthorized());
        for (String token : List.of(bearer(AccountRole.STUDENT), bearer(AccountRole.ADVISOR))) {
            for (var request : List.of(get(url), post(url).content(body("CNTT")), put(path).content(body("CNTT")),
                    patch(path + "/status").content("{\"status\":\"ACTIVE\"}"), delete(path))) {
                mvc.perform(request.header("Authorization", token).contentType("application/json"))
                        .andExpect(status().isForbidden());
            }
        }
    }

    @Test
    void inactiveMajorRemainsOnProfileButCannotBeSelectedForRegistrationOrDeleted() throws Exception {
        var major = catalogs.create(CatalogType.MAJOR, "Kỹ thuật");
        Account student = account(AccountRole.STUDENT);
        students.save(new StudentProfile(student, majors.findById(major.id()).orElseThrow(), null, null, null));
        catalogs.rename(CatalogType.MAJOR, major.id(), "Kỹ thuật mới");
        catalogs.updateStatus(CatalogType.MAJOR, major.id(), CatalogStatus.INACTIVE);
        assertThat(users.getUser(student.getId()).majorName()).isEqualTo("Kỹ thuật mới");
        var request = new RegisterRequest("An", "new@example.com", "Pass1234", major.id(), null, null, null, null);
        assertThatThrownBy(() -> registration.startRegistration(request)).isInstanceOf(IllegalArgumentException.class);
        mvc.perform(delete(API + "MAJOR/" + major.id()).header("Authorization", admin))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message")
                        .value("Catalog item is in use. Deactivate it instead."));
        assertThat(majors.existsById(major.id())).isTrue();
    }

    @Test
    void deactivateDepartmentHidesOnlyNewChoicesAndKeepsAdvisorProfile() {
        Account student = account(AccountRole.STUDENT);
        Account advisor = account(AccountRole.ADVISOR);
        Department department = departments.save(new Department("Phòng tư vấn"));
        advisors.save(new AdvisorProfile(advisor, department, null, null));
        catalogs.updateStatus(CatalogType.DEPARTMENT, department.getId(), CatalogStatus.INACTIVE);
        assertThat(chat.getContacts(student.getId())).extracting(ChatContactResponse::accountId)
                .doesNotContain(advisor.getId());
        assertThat(users.getUser(advisor.getId()).departmentName()).isEqualTo(department.getName());
        assertThatThrownBy(() -> catalogs.delete(CatalogType.DEPARTMENT, department.getId()))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
        catalogs.updateStatus(CatalogType.DEPARTMENT, department.getId(), CatalogStatus.ACTIVE);
        assertThat(chat.getContacts(student.getId())).extracting(ChatContactResponse::accountId)
                .contains(advisor.getId());
    }

    @ParameterizedTest
    @EnumSource(CatalogType.class)
    void concurrentCreatesWaitForTheSameNameInOneGroup(CatalogType type) throws Exception {
        try (var pool = Executors.newSingleThreadExecutor()) {
            var duplicate = transaction.execute(tx -> {
                catalogs.create(type, "Kế toán");
                var result = pool.submit(() -> mvc.perform(post(API + type).header("Authorization", admin)
                        .contentType("application/json").content(body("  KẾ TOÁN  ")))
                        .andReturn().getResponse().getStatus());
                awaitBlockedTransaction();
                return result;
            });
            assertThat(duplicate.get(10, TimeUnit.SECONDS)).isEqualTo(HttpStatus.CONFLICT.value());
        }
        assertThat(catalogs.search(type, "Kế toán", null, 0, 10).getTotalElements()).isOne();
    }

    @Test
    void concurrentRenamesCanReuseNameAfterRollback() throws Exception {
        var type = CatalogType.MAJOR;
        var first = catalogs.create(type, "Tên thứ nhất");
        var second = catalogs.create(type, "Tên thứ hai");
        try (var pool = Executors.newSingleThreadExecutor()) {
            var rename = transaction.execute(tx -> {
                catalogs.rename(type, first.id(), "Kiểm toán");
                var result = pool.submit(() -> catalogs.rename(type, second.id(), "KIỂM TOÁN"));
                awaitBlockedTransaction();
                tx.setRollbackOnly();
                return result;
            });
            assertThat(rename.get(10, TimeUnit.SECONDS).name()).isEqualTo("KIỂM TOÁN");
        }
        assertThat(majors.findById(first.id()).orElseThrow().getName()).isEqualTo(first.name());
        assertThat(majors.findById(second.id()).orElseThrow().getName()).isEqualTo("KIỂM TOÁN");
    }

    @ParameterizedTest
    @EnumSource(CatalogType.class)
    void concurrentCreateAndRenameOnlyOneCanClaimName(CatalogType type) throws Exception {
        var item = catalogs.create(type, "Khóa cũ");
        var start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var create = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return mvc.perform(post(API + type).header("Authorization", admin).contentType("application/json")
                        .content(body("Khóa 2026"))).andReturn().getResponse().getStatus();
            });
            var rename = pool.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return mvc.perform(put(API + type + "/" + item.id()).header("Authorization", admin)
                        .contentType("application/json").content(body("KHÓA 2026")))
                        .andReturn().getResponse().getStatus();
            });
            assertThat(List.of(create.get(10, TimeUnit.SECONDS), rename.get(10, TimeUnit.SECONDS)))
                    .isIn(List.of(201, 409), List.of(409, 200));
        }
        assertThat(catalogs.search(type, "khóa 2026", null, 0, 10).getTotalElements()).isOne();
    }

    @Test
    void deleteCannotRemoveDepartmentReferencedByConcurrentProfile() throws Exception {
        var department = departments.save(new Department("Phòng đào tạo"));
        var advisor = account(AccountRole.ADVISOR);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var deletion = transaction.execute(tx -> {
                advisors.saveAndFlush(new AdvisorProfile(advisor, department, null, null));
                var result = pool.submit(() -> mvc.perform(delete(API + "DEPARTMENT/" + department.getId())
                        .header("Authorization", admin)).andReturn().getResponse().getStatus());

                awaitBlockedTransaction();
                return result;
            });
            assertThat(deletion.get(10, TimeUnit.SECONDS)).isEqualTo(HttpStatus.CONFLICT.value());
        }
        assertThat(users.getUser(advisor.getId()).departmentName()).isEqualTo(department.getName());
    }

    private void awaitBlockedTransaction() {
        await().pollInSameThread().atMost(5, TimeUnit.SECONDS).until(() -> jdbc.queryForObject("""
                select exists (select 1 from pg_locks where not granted
                    and pg_backend_pid() = any(pg_blocking_pids(pid)))
                """, Boolean.class));
    }

    private Account account(AccountRole role) {
        return accounts.save(new Account("An", UUID.randomUUID() + "@example.com", "test", role,
                AccountAccessStatus.ACTIVE, false));
    }

    private String bearer(AccountRole role) {
        return "Bearer " + tokens.issue(account(role)).accessToken();
    }

    private String body(String name) {
        return json.writeValueAsString(new CatalogNameRequest(name));
    }
}

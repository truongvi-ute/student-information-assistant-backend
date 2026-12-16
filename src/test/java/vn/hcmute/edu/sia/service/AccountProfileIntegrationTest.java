package vn.hcmute.edu.sia.service;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;

import vn.hcmute.edu.sia.dto.internal.AvatarFile;
import vn.hcmute.edu.sia.dto.request.UpdateProfileRequest;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.AdvisorProfile;
import vn.hcmute.edu.sia.entity.Cohort;
import vn.hcmute.edu.sia.entity.Department;
import vn.hcmute.edu.sia.entity.EducationSystem;
import vn.hcmute.edu.sia.entity.Major;
import vn.hcmute.edu.sia.entity.StudentProfile;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.AdvisorProfileRepository;
import vn.hcmute.edu.sia.repository.CohortRepository;
import vn.hcmute.edu.sia.repository.DepartmentRepository;
import vn.hcmute.edu.sia.repository.EducationSystemRepository;
import vn.hcmute.edu.sia.repository.MajorRepository;
import vn.hcmute.edu.sia.repository.StudentProfileRepository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(PostgresTestSchemaExtension.class)
@SpringBootTest(properties = "spring.data.redis.database=14")
class AccountProfileIntegrationTest {
    private static final String ME = "/api/users/me";
    private static final String OPTIONS = ME + "/academic-options";

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestSchemaExtension::getSchemaUrl);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.username", PostgresTestSchemaExtension::getUsername);
        registry.add("spring.datasource.password", PostgresTestSchemaExtension::getPassword);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired private WebApplicationContext context;
    @Autowired private RefreshTokenService tokens;
    @Autowired private AccountService service;
    @Autowired private AccountRepository accounts;
    @Autowired private StudentProfileRepository students;
    @Autowired private AdvisorProfileRepository advisors;
    @Autowired private MajorRepository majors;
    @Autowired private EducationSystemRepository systems;
    @Autowired private CohortRepository cohorts;
    @Autowired private DepartmentRepository departments;
    @Autowired private TransactionTemplate transaction;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean private AvatarStorageService storage;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void studentSelectsActiveOptionsThenClearsOnlyRequestedFields() throws Exception {
        var student = account(AccountRole.STUDENT);
        students.save(new StudentProfile(student, null, null, null, null));
        String token = bearer(student);
        var major = majors.save(new Major("Kế toán"));
        var system = systems.save(new EducationSystem("Chính quy"));
        var cohort = cohorts.save(new Cohort("2026"));
        var old = new Major("Ngành ngừng sử dụng");
        old.deactivate();
        majors.save(old);

        mvc.perform(get(OPTIONS).header("Authorization", token)).andExpect(status().isOk())
                .andExpect(jsonPath("$.majors[*].id", hasItem(major.getId().toString())))
                .andExpect(jsonPath("$.majors[*].id", not(hasItem(old.getId().toString()))))
                .andExpect(jsonPath("$.educationSystems").isNotEmpty())
                .andExpect(jsonPath("$.cohorts").isNotEmpty());
        mvc.perform(multipart(HttpMethod.PATCH, ME).header("Authorization", token)
                        .param("fullName", "  Nguyễn An  ").param("majorId", major.getId().toString())
                        .param("educationSystemId", system.getId().toString()).param("cohortId", cohort.getId().toString())
                        .param("academicContext", "  Năm nhất  "))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fullName").value("Nguyễn An"))
                .andExpect(jsonPath("$.studentProfile.major.name").value("Kế toán"))
                .andExpect(jsonPath("$.studentProfile.educationSystem.name").value("Chính quy"))
                .andExpect(jsonPath("$.studentProfile.cohort.name").value("2026"))
                .andExpect(jsonPath("$.advisorProfile").doesNotExist());

        major.deactivate();
        majors.save(major);
        mvc.perform(multipart(HttpMethod.PATCH, ME).header("Authorization", token)
                        .param("majorId", major.getId().toString()).param("fullName", "An")
                        .param("cohortId", "").param("academicContext", ""))
                .andExpect(status().isOk());
        mvc.perform(get(ME).header("Authorization", bearer(student))).andExpect(status().isOk())
                .andExpect(jsonPath("$.studentProfile.major.status").value("INACTIVE"))
                .andExpect(jsonPath("$.studentProfile.educationSystem.name").value("Chính quy"))
                .andExpect(jsonPath("$.studentProfile.cohort").doesNotExist())
                .andExpect(jsonPath("$.studentProfile.academicContext").doesNotExist());
        for (String id : new String[]{old.getId().toString(), UUID.randomUUID().toString(), "invalid"}) {
            mvc.perform(multipart(HttpMethod.PATCH, ME).header("Authorization", token)
                            .param("majorId", id).param("fullName", "Invalid"))
                    .andExpect(status().isBadRequest());
        }
        assertThat(service.getMyProfile(student.getId()).fullName()).isEqualTo("An");
        verifyNoInteractions(storage);
    }

    @Test
    void advisorCanClearOptionalFieldsButCannotChangeDepartment() throws Exception {
        var advisor = account(AccountRole.ADVISOR);
        var department = departments.save(new Department("Phòng đào tạo"));
        advisors.save(new AdvisorProfile(advisor, department, null, null));
        String token = bearer(advisor);
        mvc.perform(multipart(HttpMethod.PATCH, ME).header("Authorization", token)
                        .param("departmentId", UUID.randomUUID().toString()).param("fullName", "Invalid"))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart(HttpMethod.PATCH, ME).header("Authorization", token)
                        .param("phoneNumber", "0123456789").param("note", "  Buổi sáng  "))
                .andExpect(status().isOk()).andExpect(jsonPath("$.advisorProfile.phoneNumber").value("0123456789"))
                .andExpect(jsonPath("$.advisorProfile.note").value("Buổi sáng"))
                .andExpect(jsonPath("$.advisorProfile.departmentName").value("Phòng đào tạo"))
                .andExpect(jsonPath("$.studentProfile").doesNotExist());
        for (String phone : new String[]{"012345678", "01234567890", "012345678a"}) {
            mvc.perform(multipart(HttpMethod.PATCH, ME).header("Authorization", token)
                            .param("phoneNumber", phone).param("fullName", "Invalid"))
                    .andExpect(status().isBadRequest());
        }
        var saved = service.getMyProfile(advisor.getId());
        assertThat(saved.fullName()).isEqualTo("An");
        assertThat(saved.advisorProfile().phoneNumber()).isEqualTo("0123456789");
        mvc.perform(multipart(HttpMethod.PATCH, ME).header("Authorization", token)
                        .param("phoneNumber", "").param("note", " "))
                .andExpect(status().isOk()).andExpect(jsonPath("$.advisorProfile.phoneNumber").doesNotExist())
                .andExpect(jsonPath("$.advisorProfile.note").doesNotExist());
        mvc.perform(get(OPTIONS).header("Authorization", token)).andExpect(status().isForbidden());
    }

    @Test
    void adminCanOnlyEditOwnCommonFields() throws Exception {
        var admin = account(AccountRole.ADMIN);
        var other = account(AccountRole.STUDENT);
        String token = bearer(admin);
        mvc.perform(multipart(HttpMethod.PATCH, ME).param("fullName", "Trang")).andExpect(status().isUnauthorized());
        mvc.perform(get(OPTIONS).header("Authorization", token)).andExpect(status().isForbidden());
        for (String field : new String[]{"majorId", "academicContext", "phoneNumber", "note"}) {
            mvc.perform(multipart(HttpMethod.PATCH, ME).header("Authorization", token).param(field, ""))
                    .andExpect(status().isBadRequest());
        }
        for (String name : new String[]{"", "  ", "\u00A0", "\u200B", " \uFEFF\u202F ", "a".repeat(151)}) {
            mvc.perform(multipart(HttpMethod.PATCH, ME).header("Authorization", token).param("fullName", name))
                    .andExpect(status().isBadRequest());
        }
        for (String field : new String[]{"accountId", "email", "role", "mustChangePassword"}) {
            mvc.perform(multipart(HttpMethod.PATCH, ME).header("Authorization", token)
                            .param("fullName", "Invalid").param(field, other.getId().toString()))
                    .andExpect(status().isBadRequest());
        }
        assertThat(service.getMyProfile(admin.getId()).fullName()).isEqualTo("An");
        mvc.perform(multipart(HttpMethod.PATCH, ME).header("Authorization", token).param("fullName", "A".repeat(150)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fullName").value("A".repeat(150)))
                .andExpect(jsonPath("$.accountId").value(admin.getId().toString()))
                .andExpect(jsonPath("$.email").value(admin.getEmail()))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.mustChangePassword").value(false));
        assertThat(service.getMyProfile(other.getId()).fullName()).isEqualTo("An");
    }

    @Test
    void rejectsSelectionIfDeactivationCommitsWhileSaving() throws Exception {
        var student = account(AccountRole.STUDENT);
        students.save(new StudentProfile(student, null, null, null, null));
        String token = bearer(student);
        var major = majors.save(new Major("Công nghệ thông tin"));
        try (var pool = Executors.newSingleThreadExecutor()) {
            var result = transaction.execute(tx -> {
                majors.findByIdForUpdate(major.getId()).orElseThrow().deactivate();
                var pending = pool.submit(() -> mvc.perform(multipart(HttpMethod.PATCH, ME)
                                .header("Authorization", token).param("majorId", major.getId().toString())
                                .param("fullName", "Invalid")).andReturn().getResponse().getStatus());
                await().pollInSameThread().atMost(5, TimeUnit.SECONDS).until(() -> jdbc.queryForObject("""
                        select exists (select 1 from pg_locks where not granted
                            and pg_backend_pid() = any(pg_blocking_pids(pid)))
                        """, Boolean.class));
                return pending;
            });
            assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo(400);
        }
        assertThat(service.getMyProfile(student.getId()).fullName()).isEqualTo("An");
        assertThat(service.getMyProfile(student.getId()).studentProfile().major()).isNull();
    }

    @Test
    void passwordChangeRequiredAllowsReadingButBlocksProfileUpdates() throws Exception {
        var admin = account(AccountRole.ADMIN);
        admin.requirePasswordChange();
        String token = bearer(accounts.save(admin));
        mvc.perform(get(ME).header("Authorization", token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mustChangePassword").value(true));
        mvc.perform(multipart(HttpMethod.PATCH, ME).header("Authorization", token).param("fullName", "Invalid"))
                .andExpect(status().isForbidden());
        assertThat(service.getMyProfile(admin.getId()).fullName()).isEqualTo("An");
    }

    @Test
    void unavailablePreviousAvatarStopsUpdateBeforeOverwriting() throws Exception {
        var admin = account(AccountRole.ADMIN);
        when(storage.load(admin.getId())).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        mvc.perform(multipart(HttpMethod.PATCH, ME).file(png()).header("Authorization", bearer(admin))
                        .param("fullName", "Invalid"))
                .andExpect(status().isServiceUnavailable());
        assertThat(service.getMyProfile(admin.getId()).fullName()).isEqualTo("An");
        verify(storage, never()).store(any(), any());
        verify(storage, never()).delete(any());
    }

    @Test
    void invalidAvatarOrConflictingActionsDoNotSaveName() throws Exception {
        var admin = account(AccountRole.ADMIN);
        String token = bearer(admin);
        mvc.perform(multipart(HttpMethod.PATCH, ME).file("file", new byte[]{1, 2})
                        .header("Authorization", token).param("fullName", "Invalid"))
                .andExpect(status().isBadRequest());
        mvc.perform(multipart(HttpMethod.PATCH, ME).file(png()).param("removeAvatar", "true")
                        .header("Authorization", token).param("fullName", "Invalid"))
                .andExpect(status().isBadRequest());
        assertThat(service.getMyProfile(admin.getId()).fullName()).isEqualTo("An");
        verifyNoInteractions(storage);
    }

    @Test
    void unexpectedOrRepeatedFileDoesNotSaveAnyChanges() throws Exception {
        var admin = account(AccountRole.ADMIN);
        String token = bearer(admin);
        var unexpected = new MockMultipartFile("avatar", "photo.png", "image/png", png().getBytes());
        for (var form : List.of(multipart(HttpMethod.PATCH, ME).file(unexpected),
                multipart(HttpMethod.PATCH, ME).file(png()).file(unexpected),
                multipart(HttpMethod.PATCH, ME).file(png()).file(png()))) {
            mvc.perform(form.header("Authorization", token).param("fullName", "Invalid"))
                    .andExpect(status().isBadRequest());
        }
        assertThat(service.getMyProfile(admin.getId()).fullName()).isEqualTo("An");
        verifyNoInteractions(storage);
    }

    @Test
    void savesNameWithAvatarAndCanRemoveIt() throws Exception {
        var admin = account(AccountRole.ADMIN);
        UUID id = admin.getId();
        String token = bearer(admin);
        var file = png();
        when(storage.load(id)).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND))
                .thenReturn(new AvatarFile("image/png", file.getBytes()));
        mvc.perform(multipart(HttpMethod.PATCH, ME).file(file).header("Authorization", token)
                        .param("fullName", "\u200BA\u00A0"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fullName").value("A"));
        verify(storage).store(eq(id), any(AvatarFile.class));
        mvc.perform(multipart(HttpMethod.PATCH, ME).header("Authorization", token).param("removeAvatar", "true"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fullName").value("A"));
        verify(storage).delete(id);
    }

    @Test
    void storageFailureRollsBackNameAndAcademicProfile() throws Exception {
        var student = account(AccountRole.STUDENT);
        UUID id = student.getId();
        students.save(new StudentProfile(student, null, null, null, "Năm nhất"));
        var previous = new AvatarFile("image/png", new byte[]{1});
        when(storage.load(id)).thenReturn(previous);
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE)).doNothing()
                .when(storage).store(eq(id), any());
        mvc.perform(multipart(HttpMethod.PATCH, ME).file(png()).header("Authorization", bearer(student))
                        .param("fullName", "Trang").param("academicContext", "Năm hai"))
                .andExpect(status().isServiceUnavailable());
        verify(storage).store(id, previous);
        var saved = service.getMyProfile(id);
        assertThat(saved.fullName()).isEqualTo("An");
        assertThat(saved.studentProfile().academicContext()).isEqualTo("Năm nhất");
    }

    @Test
    void rollbackRestoresRemovedAvatarAndCleansUpFirstUpload() throws Exception {
        UUID id = account(AccountRole.ADMIN).getId();
        var previous = new AvatarFile("image/png", new byte[]{1});
        when(storage.load(id)).thenReturn(previous).thenThrow(new ResponseStatusException(HttpStatus.NOT_FOUND));
        var remove = new UpdateProfileRequest("Trang", null, null, null, null, null, null, null, true);
        var upload = new UpdateProfileRequest("Trang", null, null, null, null, null, null, png(), false);
        for (var request : List.of(remove, upload)) {
            transaction.executeWithoutResult(tx -> {
                service.updateMyProfile(id, request);
                tx.setRollbackOnly();
            });
        }
        var order = inOrder(storage);
        order.verify(storage).delete(id);
        order.verify(storage).store(id, previous);
        order.verify(storage).store(eq(id), any());
        order.verify(storage).delete(id);
        assertThat(service.getMyProfile(id).fullName()).isEqualTo("An");
    }

    @Test
    void readerWaitsForRollbackBeforeLoadingAvatar() throws Exception {
        UUID id = account(AccountRole.ADMIN).getId();
        var previous = new AvatarFile("image/png", new byte[]{1});
        when(storage.load(id)).thenReturn(previous);
        var upload = new UpdateProfileRequest("Trang", null, null, null, null, null, null, png(), false);
        try (var pool = Executors.newSingleThreadExecutor()) {
            var read = transaction.execute(tx -> {
                service.updateMyProfile(id, upload);
                tx.setRollbackOnly();
                var pending = pool.submit(() -> service.getAvatar(id, id));
                assertThatThrownBy(() -> pending.get(300, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                return pending;
            });
            assertThat(read.get(5, TimeUnit.SECONDS)).isEqualTo(previous);
            var order = inOrder(storage);
            order.verify(storage).store(id, previous);
            order.verify(storage).load(id);
        }
    }

    @Test
    void newUploadWaitsForPreviousAvatarRestoration() throws Exception {
        UUID id = account(AccountRole.ADMIN).getId();
        var previous = new AvatarFile("image/png", new byte[]{1});
        when(storage.load(id)).thenReturn(previous);
        var restoring = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        doAnswer(call -> {
            restoring.countDown();
            resume.await(10, TimeUnit.SECONDS);
            return null;
        }).when(storage).store(id, previous);
        var remove = new UpdateProfileRequest("Trang", null, null, null, null, null, null, null, true);
        var next = png();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> transaction.executeWithoutResult(tx -> {
                service.updateMyProfile(id, remove);
                tx.setRollbackOnly();
            }));
            assertThat(restoring.await(5, TimeUnit.SECONDS)).isTrue();
            var second = pool.submit(() -> service.updateAvatar(id, next));
            try {
                assertThatThrownBy(() -> second.get(300, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
            } finally {
                resume.countDown();
            }
            first.get(5, TimeUnit.SECONDS);
            second.get(5, TimeUnit.SECONDS);
            var order = inOrder(storage);
            order.verify(storage).store(id, previous);
            order.verify(storage).store(eq(id), argThat(avatar -> avatar != previous));
        }
    }

    private MockMultipartFile png() throws Exception {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", output);
        return new MockMultipartFile("file", "photo.png", "image/png", output.toByteArray());
    }

    private Account account(AccountRole role) {
        return accounts.save(new Account("An", UUID.randomUUID() + "@example.com", "test", role,
                AccountAccessStatus.ACTIVE, false));
    }

    private String bearer(Account account) {
        return "Bearer " + tokens.issue(account).accessToken();
    }
}

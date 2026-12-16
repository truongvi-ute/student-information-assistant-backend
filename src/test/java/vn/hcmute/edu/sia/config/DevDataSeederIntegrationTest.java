package vn.hcmute.edu.sia.config;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import vn.hcmute.edu.sia.entity.Department;
import vn.hcmute.edu.sia.enums.CatalogStatus;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.AdvisorProfileRepository;
import vn.hcmute.edu.sia.repository.DepartmentRepository;
import vn.hcmute.edu.sia.repository.StudentProfileRepository;
import vn.hcmute.edu.sia.service.PostgresTestSchemaExtension;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(PostgresTestSchemaExtension.class)
@SpringBootTest
@Transactional
class DevDataSeederIntegrationTest {

    private final String testPassword = UUID.randomUUID().toString();

    @DynamicPropertySource
    static void postgres(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestSchemaExtension::getSchemaUrl);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.username", PostgresTestSchemaExtension::getUsername);
        registry.add("spring.datasource.password", PostgresTestSchemaExtension::getPassword);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired private AccountRepository accounts;
    @Autowired private StudentProfileRepository students;
    @Autowired private AdvisorProfileRepository advisors;
    @Autowired private DepartmentRepository departments;
    @Autowired private PasswordEncoder encoder;
    @Autowired private TransactionTemplate transaction;

    @Test
    void inactiveSeedDepartmentDoesNotReceiveANewAdvisor() throws Exception {
        Department inactive = new Department("TEST department");
        inactive.deactivate();
        departments.saveAndFlush(inactive);

        seed();

        assertThat(accounts.findByEmail("student.test@example.com")).isPresent();
        assertThat(accounts.findByEmail("admin.test@example.com")).isPresent();
        assertThat(accounts.findByEmail("advisor.test@example.com")).isEmpty();
        assertThat(advisors.count()).isZero();
        assertThat(departments.count()).isOne();
        assertThat(inactive.getStatus()).isEqualTo(CatalogStatus.INACTIVE);

        Department active = departments.saveAndFlush(new Department("Phòng Đào tạo"));
        seed();
        assertThat(advisors.findAll()).singleElement()
                .satisfies(profile -> assertThat(profile.getDepartment().getId()).isEqualTo(active.getId()));
    }

    @Test
    void restartPreservesExistingProfileAndDoesNotRecreateRenamedDepartment() throws Exception {
        seed();
        var profile = advisors.findAll().getFirst();
        Department department = profile.getDepartment();
        assertThat(department.isActive()).isTrue();
        department.rename("Phòng Công tác sinh viên");
        department.deactivate();
        departments.flush();

        seed();

        assertThat(departments.count()).isOne();
        assertThat(department.isActive()).isFalse();
        assertThat(advisors.findAll()).containsExactly(profile);
        assertThat(profile.getDepartment().getId()).isEqualTo(department.getId());
    }

    private void seed() throws Exception {
        new DevDataSeeder().seedTestAccounts(accounts, students, advisors, departments, encoder, transaction,
                testPassword).run();
    }
}

package vn.hcmute.edu.sia.service.implement;

import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import vn.hcmute.edu.sia.dto.response.AdminCatalogResponse;
import vn.hcmute.edu.sia.entity.CatalogItem;
import vn.hcmute.edu.sia.entity.Cohort;
import vn.hcmute.edu.sia.entity.Department;
import vn.hcmute.edu.sia.entity.EducationSystem;
import vn.hcmute.edu.sia.entity.Major;
import vn.hcmute.edu.sia.enums.CatalogStatus;
import vn.hcmute.edu.sia.enums.CatalogType;
import vn.hcmute.edu.sia.repository.CatalogRepository;
import vn.hcmute.edu.sia.repository.CohortRepository;
import vn.hcmute.edu.sia.repository.DepartmentRepository;
import vn.hcmute.edu.sia.repository.EducationSystemRepository;
import vn.hcmute.edu.sia.repository.MajorRepository;
import vn.hcmute.edu.sia.service.AdminCatalogService;

@Service
@RequiredArgsConstructor
@Transactional
public class AdminCatalogServiceImpl implements AdminCatalogService {

    private final MajorRepository majors;
    private final EducationSystemRepository educationSystems;
    private final CohortRepository cohorts;
    private final DepartmentRepository departments;

    @Override
    @Transactional(readOnly = true)
    public Page<AdminCatalogResponse> search(CatalogType type, String keyword, CatalogStatus status, int page, int size) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid page or size.");
        }
        return repository(type).search(normalizeText(keyword), status, PageRequest.of(page, size))
                .map(AdminCatalogResponse::from);
    }

    @Override
    public AdminCatalogResponse create(CatalogType type, String name) {
        String value = validateName(type, name);
        checkNameAvailable(type, value, null);
        CatalogItem item = switch (type) {
            case MAJOR -> majors.save(new Major(value));
            case EDUCATION_SYSTEM -> educationSystems.save(new EducationSystem(value));
            case COHORT -> cohorts.save(new Cohort(value));
            case DEPARTMENT -> departments.save(new Department(value));
        };
        return AdminCatalogResponse.from(item);
    }

    @Override
    public AdminCatalogResponse rename(CatalogType type, UUID id, String name) {
        String value = validateName(type, name);
        CatalogItem item = requireItem(type, id);
        checkNameAvailable(type, value, id);
        item.rename(value);
        return AdminCatalogResponse.from(item);
    }

    @Override
    public AdminCatalogResponse updateStatus(CatalogType type, UUID id, CatalogStatus status) {
        if (status == null) {
            throw new IllegalArgumentException("Catalog status is required.");
        }
        CatalogItem item = requireItem(type, id);
        if (item.getStatus() != status) {
            switch (status) {
                case ACTIVE -> item.activate();
                case INACTIVE -> item.deactivate();
            }
        }
        return AdminCatalogResponse.from(item);
    }

    @Override
    public void delete(CatalogType type, UUID id) {
        CatalogRepository<?> repository = repository(type);
        requireItem(type, id);
        try {
            repository.deleteById(id);
            // Để khóa ngoại RESTRICT kiểm tra cả hồ sơ phát sinh đồng thời trước khi trả kết quả.
            repository.flush();
        } catch (DataIntegrityViolationException exception) {
            if (exception.getCause() instanceof ConstraintViolationException violation
                    && "23503".equals(violation.getSQLState())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Catalog item is in use. Deactivate it instead.");
            }
            throw exception;
        }
    }

    private CatalogRepository<?> repository(CatalogType type) {
        return switch (type) {
            case MAJOR -> majors;
            case EDUCATION_SYSTEM -> educationSystems;
            case COHORT -> cohorts;
            case DEPARTMENT -> departments;
        };
    }

    private CatalogItem requireItem(CatalogType type, UUID id) {
        return repository(type).findByIdForUpdate(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Catalog item not found."));
    }

    private String normalizeText(String text) {
        String value = text == null ? "" : text.replaceAll("[\\p{Zs}\\u200B\\uFEFF]", " ").strip();
        if (value.codePoints().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Catalog text must not contain control characters.");
        }
        return value;
    }

    private String validateName(CatalogType type, String name) {
        String value = normalizeText(name);
        if (value.isEmpty()) {
            throw new IllegalArgumentException("Catalog name must not be blank.");
        }
        int limit = type == CatalogType.COHORT ? 100 : 150;
        if (value.codePointCount(0, value.length()) > limit) {
            throw new IllegalArgumentException("Catalog name must not exceed " + limit + " characters.");
        }
        return value;
    }

    private void checkNameAvailable(CatalogType type, String name, UUID excludedId) {
        CatalogRepository<?> repository = repository(type);
        // Khóa tên trước khi kiểm tra vì tên mới chưa có bản ghi để khóa.
        repository.lockCatalogName(type.name(), name);
        if (repository.existsByCatalogName(name, excludedId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Catalog name already exists in this group.");
        }
    }
}

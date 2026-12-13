package vn.hcmute.edu.sia.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import vn.hcmute.edu.sia.entity.Department;
import vn.hcmute.edu.sia.enums.CatalogStatus;

public interface DepartmentRepository extends JpaRepository<Department, UUID> {
    List<Department> findAllByStatus(CatalogStatus status);

    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<Department> findByIdAndStatus(UUID id, CatalogStatus status);
}

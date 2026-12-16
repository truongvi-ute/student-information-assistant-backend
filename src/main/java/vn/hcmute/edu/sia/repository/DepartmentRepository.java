package vn.hcmute.edu.sia.repository;

import java.util.List;

import vn.hcmute.edu.sia.entity.Department;
import vn.hcmute.edu.sia.enums.CatalogStatus;

public interface DepartmentRepository extends CatalogRepository<Department> {
    List<Department> findAllByStatus(CatalogStatus status);
}

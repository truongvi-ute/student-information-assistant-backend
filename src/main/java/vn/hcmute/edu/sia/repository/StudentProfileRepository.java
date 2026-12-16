package vn.hcmute.edu.sia.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import vn.hcmute.edu.sia.entity.StudentProfile;

public interface StudentProfileRepository extends JpaRepository<StudentProfile, UUID> {
    boolean existsByAccount_Id(UUID accountId);

    @EntityGraph(attributePaths = {"major", "educationSystem", "cohort"})
    Optional<StudentProfile> findByAccount_Id(UUID accountId);
}

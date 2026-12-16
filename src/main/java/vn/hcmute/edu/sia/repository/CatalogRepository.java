package vn.hcmute.edu.sia.repository;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.NoRepositoryBean;

import vn.hcmute.edu.sia.entity.CatalogItem;
import vn.hcmute.edu.sia.enums.CatalogStatus;

@NoRepositoryBean
public interface CatalogRepository<T extends CatalogItem> extends JpaRepository<T, UUID> {

    @Query("""
            select c from #{#entityName} c
            where (:status is null or c.status = :status)
              and locate(lower(:keyword), lower(c.name)) > 0
            order by lower(c.name), c.id
            """)
    Page<T> search(String keyword, CatalogStatus status, Pageable pageable);

    @Query(value = """
            SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(:groupName || ':' || lower(:name), 0))
            """, nativeQuery = true)
    void lockCatalogName(String groupName, String name);

    @Query("""
            select count(c) > 0 from #{#entityName} c
            where lower(trim(c.name)) = lower(:name)
              and (:excludedId is null or c.id <> :excludedId)
            """)
    boolean existsByCatalogName(String name, UUID excludedId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from #{#entityName} c where c.id = :id")
    Optional<T> findByIdForUpdate(UUID id);

    boolean existsByIdAndStatus(UUID id, CatalogStatus status);

    @Lock(LockModeType.PESSIMISTIC_READ)
    Optional<T> findByIdAndStatus(UUID id, CatalogStatus status);
}

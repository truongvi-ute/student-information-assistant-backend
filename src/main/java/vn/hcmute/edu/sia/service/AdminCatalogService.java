package vn.hcmute.edu.sia.service;

import java.util.UUID;

import org.springframework.data.domain.Page;
import vn.hcmute.edu.sia.dto.response.AdminCatalogResponse;
import vn.hcmute.edu.sia.enums.CatalogStatus;
import vn.hcmute.edu.sia.enums.CatalogType;

public interface AdminCatalogService {
    Page<AdminCatalogResponse> search(CatalogType type, String keyword, CatalogStatus status, int page, int size);

    AdminCatalogResponse create(CatalogType type, String name);

    AdminCatalogResponse rename(CatalogType type, UUID id, String name);

    AdminCatalogResponse updateStatus(CatalogType type, UUID id, CatalogStatus status);

    void delete(CatalogType type, UUID id);
}

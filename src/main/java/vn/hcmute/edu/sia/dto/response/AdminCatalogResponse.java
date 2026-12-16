package vn.hcmute.edu.sia.dto.response;

import java.time.OffsetDateTime;
import java.util.UUID;

import vn.hcmute.edu.sia.entity.CatalogItem;
import vn.hcmute.edu.sia.enums.CatalogStatus;

public record AdminCatalogResponse(UUID id, String name, CatalogStatus status, OffsetDateTime updatedAt) {

    public static AdminCatalogResponse from(CatalogItem item) {
        return new AdminCatalogResponse(item.getId(), item.getName(), item.getStatus(), item.getUpdatedAt());
    }
}

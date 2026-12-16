package vn.hcmute.edu.sia.dto.response;

import java.util.List;
import java.util.UUID;

import vn.hcmute.edu.sia.entity.CatalogItem;
import vn.hcmute.edu.sia.enums.CatalogStatus;

public record AcademicOptionsResponse(List<Option> majors, List<Option> educationSystems, List<Option> cohorts) {
    public record Option(UUID id, String name, CatalogStatus status) {
        public static Option from(CatalogItem item) {
            return item == null ? null : new Option(item.getId(), item.getName(), item.getStatus());
        }
    }
}

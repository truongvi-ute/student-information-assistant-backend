package vn.hcmute.edu.sia.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record UpdateCatalogStatusRequest(
        @NotNull
        @Pattern(regexp = "ACTIVE|INACTIVE", message = "Status must be ACTIVE or INACTIVE.")
        String status
) {
}

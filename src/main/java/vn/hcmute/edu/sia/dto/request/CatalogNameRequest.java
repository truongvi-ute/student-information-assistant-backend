package vn.hcmute.edu.sia.dto.request;

import jakarta.validation.constraints.NotBlank;

public record CatalogNameRequest(@NotBlank String name) {
}

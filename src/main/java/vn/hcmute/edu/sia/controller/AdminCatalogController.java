package vn.hcmute.edu.sia.controller;

import java.util.UUID;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import vn.hcmute.edu.sia.dto.request.CatalogNameRequest;
import vn.hcmute.edu.sia.dto.request.UpdateCatalogStatusRequest;
import vn.hcmute.edu.sia.dto.response.AdminCatalogResponse;
import vn.hcmute.edu.sia.enums.CatalogStatus;
import vn.hcmute.edu.sia.enums.CatalogType;
import vn.hcmute.edu.sia.service.AdminCatalogService;

@RestController
@RequestMapping("/api/admin/catalogs/{type}")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminCatalogController {

    private final AdminCatalogService adminCatalogService;

    @GetMapping
    public PagedModel<AdminCatalogResponse> search(
            @PathVariable CatalogType type,
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(required = false) CatalogStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size
    ) {
        return new PagedModel<>(adminCatalogService.search(type, keyword, status, page, size));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AdminCatalogResponse create(@PathVariable CatalogType type, @Valid @RequestBody CatalogNameRequest request) {
        return adminCatalogService.create(type, request.name());
    }

    @PutMapping("/{id}")
    public AdminCatalogResponse rename(
            @PathVariable CatalogType type, @PathVariable UUID id, @Valid @RequestBody CatalogNameRequest request
    ) {
        return adminCatalogService.rename(type, id, request.name());
    }

    @PatchMapping("/{id}/status")
    public AdminCatalogResponse updateStatus(
            @PathVariable CatalogType type, @PathVariable UUID id, @Valid @RequestBody UpdateCatalogStatusRequest request
    ) {
        return adminCatalogService.updateStatus(type, id, CatalogStatus.valueOf(request.status()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable CatalogType type, @PathVariable UUID id) {
        adminCatalogService.delete(type, id);
    }
}

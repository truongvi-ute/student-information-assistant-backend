package vn.hcmute.edu.sia.controller;

import java.util.UUID;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.web.PagedModel;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import vn.hcmute.edu.sia.dto.request.CreateAdvisorRequest;
import vn.hcmute.edu.sia.dto.request.UpdateAccountStatusRequest;
import vn.hcmute.edu.sia.dto.response.AdminUserResponse;
import vn.hcmute.edu.sia.dto.response.AdminUserSummary;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.security.AccountPrincipal;
import vn.hcmute.edu.sia.service.AdminUserService;

@RestController
@RequestMapping("/api/admin/users")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminUserController {

    private final AdminUserService adminUserService;

    @GetMapping
    public PagedModel<AdminUserSummary> searchUsers(
            @RequestParam(defaultValue = "") String keyword,
            @RequestParam(required = false) AccountRole role,
            @RequestParam(required = false) AccountAccessStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size
    ) {
        return new PagedModel<>(adminUserService.searchUsers(keyword, role, status, page, size));
    }

    @GetMapping("/{id}")
    public AdminUserResponse getUser(@PathVariable UUID id) {
        return adminUserService.getUser(id);
    }

    @PostMapping("/advisors")
    @ResponseStatus(HttpStatus.CREATED)
    public AdminUserResponse createAdvisor(
            @AuthenticationPrincipal AccountPrincipal principal,
            @Valid @RequestBody CreateAdvisorRequest request
    ) {
        return adminUserService.createAdvisor(principal.getAccountId(), request);
    }

    @PatchMapping("/{id}/status")
    public AdminUserResponse updateStatus(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "false") boolean retryRevocation,
            @Valid @RequestBody UpdateAccountStatusRequest request
    ) {
        if (retryRevocation) {
            if (request.status() != AccountAccessStatus.BLOCKED) {
                throw new IllegalArgumentException("Session revocation requires BLOCKED status.");
            }
            return adminUserService.revokeBlockedSessions(id);
        }
        return adminUserService.updateStatus(principal.getAccountId(), id, request.status());
    }
}

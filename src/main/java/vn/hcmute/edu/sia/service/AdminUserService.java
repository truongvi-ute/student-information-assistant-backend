package vn.hcmute.edu.sia.service;

import java.util.UUID;

import org.springframework.data.domain.Page;
import vn.hcmute.edu.sia.dto.request.CreateAdvisorRequest;
import vn.hcmute.edu.sia.dto.response.AdminUserResponse;
import vn.hcmute.edu.sia.dto.response.AdminUserSummary;
import vn.hcmute.edu.sia.dto.response.CreateAdvisorResponse;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;

public interface AdminUserService {
    Page<AdminUserSummary> searchUsers(String keyword, AccountRole role, AccountAccessStatus status, int page, int size);

    AdminUserResponse getUser(UUID id);

    CreateAdvisorResponse createAdvisor(CreateAdvisorRequest request);

    AdminUserResponse updateStatus(UUID id, AccountAccessStatus status);

    AdminUserResponse revokeBlockedSessions(UUID id);
}

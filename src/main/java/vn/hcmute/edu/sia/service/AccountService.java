package vn.hcmute.edu.sia.service;

import org.springframework.web.multipart.MultipartFile;
import vn.hcmute.edu.sia.dto.internal.AvatarFile;
import vn.hcmute.edu.sia.dto.request.UpdateProfileRequest;
import vn.hcmute.edu.sia.dto.response.AcademicOptionsResponse;
import vn.hcmute.edu.sia.dto.response.AccountProfileResponse;

import java.util.UUID;

public interface AccountService {
    AccountProfileResponse getMyProfile(UUID accountId);

    AccountProfileResponse updateMyProfile(UUID accountId, UpdateProfileRequest request);

    AcademicOptionsResponse getAcademicOptions();

    void updateAvatar(UUID accountId, MultipartFile file);

    void deleteAvatar(UUID accountId);

    AvatarFile getAvatar(UUID viewerId, UUID accountId);
}

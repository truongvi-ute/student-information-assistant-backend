package vn.hcmute.edu.sia.dto.request;

import org.springframework.web.multipart.MultipartFile;

public record UpdateProfileRequest(
        String fullName,
        String majorId,
        String educationSystemId,
        String cohortId,
        String academicContext,
        String phoneNumber,
        String note,
        MultipartFile file,
        Boolean removeAvatar
) {}

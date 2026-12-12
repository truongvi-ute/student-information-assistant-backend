package vn.hcmute.edu.sia.dto.request;

import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import vn.hcmute.edu.sia.util.EmailNormalizer;

public record CreateAdvisorRequest(
        @NotBlank @Size(max = 150) String fullName,
        @NotBlank @Email @Size(max = 255) String email,
        @NotNull UUID departmentId,
        @NotBlank String initialPassword,
        String phoneNumber,
        String note
) {
    public CreateAdvisorRequest {
        email = EmailNormalizer.normalize(email);
    }

    @Override
    public String toString() {
        return "CreateAdvisorRequest[departmentId=" + departmentId + "]";
    }
}

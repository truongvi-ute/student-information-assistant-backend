package vn.hcmute.edu.sia.dto.request;

import java.util.UUID;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record VerifyRegisterOtpRequest(

        @NotBlank(message = "Email must not be blank")
        @Email(message = "Email format is invalid")
        @Size(max = 255, message = "Email must not exceed 255 characters")
        String email,

        @NotNull(message = "Registration ID is required")
        UUID registrationId,

        // Kiểm tra định dạng trong OtpService để ghi nhận cả lần nhập sai định dạng.
        String otp
) {
}
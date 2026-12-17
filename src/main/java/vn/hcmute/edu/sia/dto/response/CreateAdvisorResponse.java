package vn.hcmute.edu.sia.dto.response;

import java.util.UUID;

public record CreateAdvisorResponse(
        UUID id,
        String fullName,
        String email,
        String initialPassword
) {
    @Override
    public String toString() {
        return "CreateAdvisorResponse[id=" + id + "]";
    }
}

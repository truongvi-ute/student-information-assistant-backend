package vn.hcmute.edu.sia.dto.request;

import jakarta.validation.constraints.NotNull;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;

public record UpdateAccountStatusRequest(
        @NotNull AccountAccessStatus status
) {
}

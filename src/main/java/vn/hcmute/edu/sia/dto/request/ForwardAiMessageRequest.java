package vn.hcmute.edu.sia.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record ForwardAiMessageRequest(
        @NotNull(message = "Advisor ID is required")
        UUID advisorId,

        @NotBlank(message = "Source AI message ID is required")
        String sourceAiMessageId,

        @Size(max = 500, message = "Note must not exceed 500 characters")
        String note,

        @NotBlank(message = "Client message ID is required")
        @Size(max = 128, message = "Client message ID must not exceed 128 characters")
        String clientMessageId
) {}

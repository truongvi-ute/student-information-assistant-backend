package vn.hcmute.edu.sia.dto.response;

import java.util.List;
import java.util.UUID;

public record DocumentFolderChangeResponse(
        List<DocumentFolderResponse> folders,
        List<UUID> changedDocumentIds
) {}

package vn.hcmute.edu.sia.dto.request;

import com.fasterxml.jackson.annotation.JsonCreator;
import java.util.List;
import java.util.UUID;

public record DocumentFolderChangeRequest(
        Action action,
        UUID folderId,
        UUID parentId,
        String name,
        List<UUID> documentIds
) {
    public enum Action { CREATE, RENAME, DELETE, ADD, REMOVE }

    @JsonCreator
    public DocumentFolderChangeRequest {
    }

    public DocumentFolderChangeRequest(Action action, UUID folderId, String name, List<UUID> documentIds) {
        this(action, folderId, null, name, documentIds);
    }
}

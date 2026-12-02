package vn.hcmute.edu.sia.dto.response;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import vn.hcmute.edu.sia.entity.FolderNode.FolderComposite;

/**
 * DTO phẳng biểu diễn một thư mục và danh sách documentId trực thuộc trả ra API /api/document-folders.
 */
public record DocumentFolderResponse(UUID id, String name, UUID parentId, List<UUID> documentIds) {

    public DocumentFolderResponse {
        Objects.requireNonNull(id, "Folder ID must not be null");
        documentIds = documentIds == null ? List.of() : List.copyOf(documentIds);
    }

    public static DocumentFolderResponse from(FolderComposite folder) {
        return new DocumentFolderResponse(
                folder.getId(),
                folder.getName(),
                folder.getParentId(),
                folder.getDirectDocumentIds()
        );
    }
}

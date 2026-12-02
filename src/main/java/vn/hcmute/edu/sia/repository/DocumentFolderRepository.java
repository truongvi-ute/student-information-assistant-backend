package vn.hcmute.edu.sia.repository;

import java.util.List;
import java.util.UUID;
import vn.hcmute.edu.sia.entity.DocumentFolderTree;

/**
 * Giao diện kho lưu trữ cây thư mục (Dependency Inversion giữa tầng Domain và PostgreSQL).
 */
public interface DocumentFolderRepository {

    DocumentFolderTree loadTree();

    void lockFolderRow(UUID folderId);

    void createFolder(UUID folderId, UUID parentId, String name);

    void renameFolder(UUID folderId, String name);

    void deleteFolder(UUID folderId);

    List<UUID> addDocuments(UUID folderId, List<UUID> documentIds);

    List<UUID> removeDocuments(UUID folderId, List<UUID> documentIds);
}

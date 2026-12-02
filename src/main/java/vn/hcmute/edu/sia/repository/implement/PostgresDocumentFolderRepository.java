package vn.hcmute.edu.sia.repository.implement;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.hcmute.edu.sia.entity.DocumentFolderTree;
import vn.hcmute.edu.sia.entity.DocumentFolderTree.FolderEntry;
import vn.hcmute.edu.sia.repository.DocumentFolderRepository;

/**
 * Cài đặt lưu trữ cây thư mục chuẩn 3NF trên 2 bảng PostgreSQL (document_folders và document_folder_items).
 */
@Repository
@RequiredArgsConstructor
public class PostgresDocumentFolderRepository implements DocumentFolderRepository {

    private final JdbcTemplate jdbc;

    @Override
    public DocumentFolderTree loadTree() {
        Map<UUID, List<UUID>> itemsByFolderId = new LinkedHashMap<>();
        jdbc.query(
                "SELECT folder_id, document_id FROM document_folder_items ORDER BY document_id ASC",
                rs -> {
                    UUID folderId = rs.getObject("folder_id", UUID.class);
                    UUID documentId = rs.getObject("document_id", UUID.class);
                    itemsByFolderId.computeIfAbsent(folderId, ignored -> new ArrayList<>()).add(documentId);
                }
        );

        List<FolderEntry> flatFolders = jdbc.query(
                "SELECT folder_id, name, parent_id FROM document_folders ORDER BY created_at ASC, folder_id ASC",
                (rs, rowNum) -> {
                    UUID folderId = rs.getObject("folder_id", UUID.class);
                    return new FolderEntry(
                            folderId,
                            rs.getString("name"),
                            rs.getObject("parent_id", UUID.class),
                            itemsByFolderId.getOrDefault(folderId, List.of())
                    );
                }
        );

        return DocumentFolderTree.fromFlatFolders(flatFolders);
    }

    @Override
    public void lockFolderRow(UUID folderId) {
        if (folderId == null) {
            return;
        }
        jdbc.queryForList(
                "SELECT folder_id FROM document_folders WHERE folder_id = ? FOR UPDATE",
                UUID.class,
                folderId
        );
    }

    @Override
    public void createFolder(UUID folderId, UUID parentId, String name) {
        try {
            jdbc.update(
                    """
                    INSERT INTO document_folders (folder_id, name, parent_id)
                    VALUES (?, ?, ?)
                    """,
                    folderId,
                    name,
                    parentId
            );
        } catch (DuplicateKeyException exception) {
            throw new IllegalStateException("A folder with this name already exists at this level", exception);
        }
    }

    @Override
    public void renameFolder(UUID folderId, String name) {
        try {
            jdbc.update(
                    "UPDATE document_folders SET name = ? WHERE folder_id = ?",
                    name,
                    folderId
            );
        } catch (DuplicateKeyException exception) {
            throw new IllegalStateException("A folder with this name already exists at this level", exception);
        }
    }

    @Override
    public void deleteFolder(UUID folderId) {
        jdbc.update("DELETE FROM document_folders WHERE folder_id = ?", folderId);
    }

    @Override
    public List<UUID> addDocuments(UUID folderId, List<UUID> documentIds) {
        List<UUID> changedIds = new ArrayList<>();
        for (UUID documentId : documentIds) {
            int inserted = jdbc.update(
                    """
                    INSERT INTO document_folder_items (folder_id, document_id)
                    VALUES (?, ?)
                    ON CONFLICT DO NOTHING
                    """,
                    folderId,
                    documentId
            );
            if (inserted > 0) {
                changedIds.add(documentId);
            }
        }
        return changedIds;
    }

    @Override
    public List<UUID> removeDocuments(UUID folderId, List<UUID> documentIds) {
        List<UUID> changedIds = new ArrayList<>();
        for (UUID documentId : documentIds) {
            int deleted = jdbc.update(
                    "DELETE FROM document_folder_items WHERE folder_id = ? AND document_id = ?",
                    folderId,
                    documentId
            );
            if (deleted > 0) {
                changedIds.add(documentId);
            }
        }
        return changedIds;
    }
}

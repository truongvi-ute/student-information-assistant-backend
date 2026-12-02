package vn.hcmute.edu.sia.entity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import vn.hcmute.edu.sia.entity.FolderNode.DocumentLeaf;
import vn.hcmute.edu.sia.entity.FolderNode.FolderComposite;

/**
 * Aggregate Root quản lý cây thư mục Composite tối đa 5 cấp và kiểm tra các bất biến nghiệp vụ.
 */
public class DocumentFolderTree {

    public static final int MAX_DEPTH = 5;

    /**
     * Bản ghi miền thuần đại diện cho một hàng thư mục và danh sách tài liệu đọc từ kho lưu trữ.
     */
    public record FolderEntry(UUID id, String name, UUID parentId, List<UUID> documentIds) {

        public FolderEntry {
            Objects.requireNonNull(id, "Folder ID must not be null");
            documentIds = documentIds == null ? List.of() : List.copyOf(documentIds);
        }

        public FolderEntry(UUID id, String name, List<UUID> documentIds) {
            this(id, name, null, documentIds);
        }
    }

    public record ValidatedCreate(UUID folderId, UUID parentId, String name) {}

    private final List<FolderComposite> roots;
    private final Map<UUID, FolderComposite> folderById;

    private DocumentFolderTree(
            List<FolderComposite> roots,
            Map<UUID, FolderComposite> folderById
    ) {
        this.roots = List.copyOf(roots);
        this.folderById = Map.copyOf(folderById);
    }

    /**
     * Dựng đồ thị GoF Composite hoàn chỉnh từ danh sách phẳng đọc từ CSDL.
     */
    public static DocumentFolderTree fromFlatFolders(List<FolderEntry> flatFolders) {
        List<FolderEntry> input = flatFolders == null ? List.of() : flatFolders;
        Map<UUID, FolderEntry> itemsById = new LinkedHashMap<>();
        Map<UUID, UUID> rawParentById = new LinkedHashMap<>();

        for (FolderEntry item : input) {
            if (item == null || item.id() == null || itemsById.containsKey(item.id())) {
                continue;
            }
            itemsById.put(item.id(), item);
            rawParentById.put(item.id(), item.parentId());
        }

        Map<UUID, FolderComposite> byId = new LinkedHashMap<>();
        for (FolderEntry item : itemsById.values()) {
            UUID safeParentId = isAcyclicParent(rawParentById, item.id(), item.parentId())
                    ? item.parentId()
                    : null;
            FolderComposite composite = new FolderComposite(item.id(), item.name(), safeParentId);
            for (UUID docId : item.documentIds()) {
                if (docId != null) {
                    composite.addChild(new DocumentLeaf(docId));
                }
            }
            byId.put(composite.getId(), composite);
        }

        List<FolderComposite> rootNodes = new ArrayList<>();
        for (FolderComposite composite : byId.values()) {
            if (composite.getParentId() != null) {
                byId.get(composite.getParentId()).addChild(composite);
            } else {
                rootNodes.add(composite);
            }
        }

        return new DocumentFolderTree(rootNodes, byId);
    }

    /**
     * Kiểm tra hợp lệ cho thao tác tạo thư mục mới (idempotent nếu folderId đã tồn tại).
     */
    public Optional<ValidatedCreate> validateCreate(UUID folderId, UUID parentId, String rawName) {
        Objects.requireNonNull(folderId, "Folder ID must not be null");
        if (folderById.containsKey(folderId)) {
            return Optional.empty();
        }
        String name = FolderComposite.requireValidName(rawName);
        if (parentId != null) {
            if (parentId.equals(folderId)) {
                throw new IllegalArgumentException("Invalid parent folder");
            }
            if (!folderById.containsKey(parentId)) {
                throw new NoSuchElementException("Parent folder not found");
            }
            if (getDepth(parentId) >= MAX_DEPTH) {
                throw new IllegalArgumentException("Folders support up to 5 levels only");
            }
        }
        ensureUniqueSiblingName(parentId, name, null);
        return Optional.of(new ValidatedCreate(folderId, parentId, name));
    }

    /**
     * Kiểm tra hợp lệ cho thao tác đổi tên thư mục.
     */
    public String validateRename(UUID folderId, String rawName) {
        FolderComposite current = requireFolder(folderId);
        String name = FolderComposite.requireValidName(rawName);
        ensureUniqueSiblingName(current.getParentId(), name, current.getId());
        return name;
    }

    public FolderComposite requireFolder(UUID folderId) {
        FolderComposite folder = folderId == null ? null : folderById.get(folderId);
        if (folder == null) {
            throw new NoSuchElementException("Folder not found");
        }
        return folder;
    }

    /**
     * Kiểm tra thư mục tồn tại và mọi documentId yêu cầu đều nằm trong phạm vi nhìn thấy của người gọi.
     */
    public List<UUID> validateDocumentSelection(
            UUID folderId,
            List<UUID> requestedIds,
            Set<UUID> visibleIds
    ) {
        requireFolder(folderId);
        if (requestedIds == null || requestedIds.isEmpty() || requestedIds.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Document IDs are required");
        }
        Set<UUID> allowedIds = visibleIds == null ? Set.of() : visibleIds;
        if (!allowedIds.containsAll(requestedIds)) {
            throw new NoSuchElementException("One or more documents are unavailable");
        }
        return List.copyOf(new LinkedHashSet<>(requestedIds));
    }

    public int countDocumentsInBranch(UUID folderId) {
        return requireFolder(folderId).countDocuments();
    }

    public Set<UUID> collectDocumentIdsInBranch(UUID folderId) {
        return requireFolder(folderId).collectDocumentIds();
    }

    /**
     * Lọc cây Composite qua {@link FolderNode#filterVisible} theo quyền xem của người dùng hiện tại.
     */
    public List<FolderComposite> visibleFolders(Set<UUID> visibleIds) {
        Set<UUID> allowed = visibleIds == null ? Set.of() : visibleIds;
        List<FolderComposite> result = new ArrayList<>();
        for (FolderNode root : roots) {
            root.filterVisible(allowed).ifPresent(filtered -> {
                if (filtered instanceof FolderComposite folder) {
                    folder.collectSubtreeFolders(result);
                }
            });
        }
        return List.copyOf(result);
    }

    private int getDepth(UUID folderId) {
        int depth = 0;
        UUID cursor = folderId;
        Set<UUID> visited = new HashSet<>();
        while (cursor != null && visited.add(cursor)) {
            FolderComposite current = folderById.get(cursor);
            if (current == null) {
                break;
            }
            depth += 1;
            cursor = current.getParentId();
        }
        return depth;
    }

    private void ensureUniqueSiblingName(UUID parentId, String name, UUID excludeFolderId) {
        String normalized = name.toLowerCase(Locale.ROOT);
        boolean duplicate = folderById.values().stream().anyMatch(folder ->
                !folder.getId().equals(excludeFolderId)
                        && Objects.equals(folder.getParentId(), parentId)
                        && folder.getName().toLowerCase(Locale.ROOT).equals(normalized));
        if (duplicate) {
            throw new IllegalStateException("A folder with this name already exists at this level");
        }
    }

    private static boolean isAcyclicParent(
            Map<UUID, UUID> rawParentById,
            UUID folderId,
            UUID parentId
    ) {
        if (parentId == null || !rawParentById.containsKey(parentId) || parentId.equals(folderId)) {
            return false;
        }
        Set<UUID> visited = new HashSet<>();
        visited.add(folderId);
        UUID cursor = parentId;
        while (cursor != null) {
            if (!visited.add(cursor)) {
                return false;
            }
            cursor = rawParentById.get(cursor);
        }
        return true;
    }
}

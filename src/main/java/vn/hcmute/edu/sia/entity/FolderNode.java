package vn.hcmute.edu.sia.entity;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Component trong GoF Composite Pattern biểu diễn chung một nút trong cây thư mục
 * (gồm hai cài đặt khép kín: {@link DocumentLeaf} cho tài liệu và {@link FolderComposite} cho thư mục).
 * Interface chỉ giữ các phép toán có ý nghĩa đồng thời ở cả Leaf và Composite (tuân thủ ISP).
 */
public sealed interface FolderNode permits FolderNode.DocumentLeaf, FolderNode.FolderComposite {

    UUID getId();

    /**
     * Đếm số tài liệu duy nhất thuộc nút này (hoặc toàn bộ nhánh con nếu là thư mục).
     */
    int countDocuments();

    /**
     * Thu thập tập ID tài liệu duy nhất thuộc nút này (hoặc toàn bộ nhánh con).
     */
    Set<UUID> collectDocumentIds();

    /**
     * Lọc đệ quy cây theo quyền xem của người dùng hiện tại.
     */
    Optional<FolderNode> filterVisible(Set<UUID> visibleDocumentIds);

    /**
     * Leaf trong Composite Pattern đại diện cho một tài liệu nằm trong thư mục.
     */
    record DocumentLeaf(UUID documentId) implements FolderNode {

        public DocumentLeaf {
            Objects.requireNonNull(documentId, "Document ID must not be null");
        }

        @Override
        public UUID getId() {
            return documentId;
        }

        @Override
        public int countDocuments() {
            return 1;
        }

        @Override
        public Set<UUID> collectDocumentIds() {
            return Set.of(documentId);
        }

        @Override
        public Optional<FolderNode> filterVisible(Set<UUID> visibleDocumentIds) {
            return visibleDocumentIds != null && visibleDocumentIds.contains(documentId)
                    ? Optional.of(this)
                    : Optional.empty();
        }
    }

    /**
     * Composite trong Composite Pattern đại diện cho một thư mục có thể chứa thư mục con và lá tài liệu.
     * Tuân thủ hướng Safety-first: chỉ Composite mới có phương thức quản lý nút con ({@link #addChild}).
     */
    final class FolderComposite implements FolderNode {

        public static final int MAX_NAME_LENGTH = 100;

        private final UUID id;
        private final String name;
        private final UUID parentId;
        private final List<FolderNode> children = new ArrayList<>();

        public FolderComposite(UUID id, String name, UUID parentId) {
            this.id = Objects.requireNonNull(id, "Folder ID must not be null");
            this.name = requireValidName(name);
            this.parentId = parentId;
        }

        /**
         * Chuẩn hóa và kiểm tra tên thư mục nằm trong khoảng 1–100 ký tự.
         */
        public static String requireValidName(String value) {
            String normalized = value == null ? "" : value.strip();
            if (normalized.isEmpty() || normalized.length() > MAX_NAME_LENGTH) {
                throw new IllegalArgumentException("Folder name must contain 1 to 100 characters");
            }
            return normalized;
        }

        @Override
        public UUID getId() {
            return id;
        }

        public String getName() {
            return name;
        }

        public UUID getParentId() {
            return parentId;
        }

        public void addChild(FolderNode child) {
            Objects.requireNonNull(child, "Child node must not be null");
            boolean alreadyPresent = children.stream().anyMatch(existing ->
                    existing.getClass().equals(child.getClass()) && existing.getId().equals(child.getId()));
            if (!alreadyPresent) {
                children.add(child);
            }
        }

        public List<FolderComposite> getSubFolders() {
            List<FolderComposite> subFolders = new ArrayList<>();
            for (FolderNode child : children) {
                if (child instanceof FolderComposite subFolder) {
                    subFolders.add(subFolder);
                }
            }
            return List.copyOf(subFolders);
        }

        public List<UUID> getDirectDocumentIds() {
            List<UUID> directDocumentIds = new ArrayList<>();
            for (FolderNode child : children) {
                if (child instanceof DocumentLeaf leaf) {
                    directDocumentIds.add(leaf.getId());
                }
            }
            return List.copyOf(directDocumentIds);
        }

        public void collectSubtreeFolders(List<FolderComposite> target) {
            target.add(this);
            for (FolderNode child : children) {
                if (child instanceof FolderComposite subFolder) {
                    subFolder.collectSubtreeFolders(target);
                }
            }
        }

        @Override
        public int countDocuments() {
            return collectDocumentIds().size();
        }

        @Override
        public Set<UUID> collectDocumentIds() {
            Set<UUID> collected = new LinkedHashSet<>();
            for (FolderNode child : children) {
                collected.addAll(child.collectDocumentIds());
            }
            return Set.copyOf(collected);
        }

        @Override
        public Optional<FolderNode> filterVisible(Set<UUID> visibleDocumentIds) {
            Set<UUID> allowed = visibleDocumentIds == null ? Set.of() : visibleDocumentIds;
            FolderComposite filtered = new FolderComposite(id, name, parentId);
            for (FolderNode child : children) {
                child.filterVisible(allowed).ifPresent(filtered::addChild);
            }
            return Optional.of(filtered);
        }
    }
}

package vn.hcmute.edu.sia.entity;

import org.junit.jupiter.api.Test;
import vn.hcmute.edu.sia.entity.DocumentFolderTree.FolderEntry;
import vn.hcmute.edu.sia.entity.FolderNode.FolderComposite;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentFolderTreeTest {

    @Test
    void compositeGraph_countsAndCollectsUniqueDocumentsAcrossNestedBranches() {
        UUID doc1 = UUID.randomUUID();
        UUID doc2 = UUID.randomUUID();
        UUID doc3 = UUID.randomUUID();
        UUID l1 = UUID.randomUUID();
        UUID l2 = UUID.randomUUID();
        UUID l3 = UUID.randomUUID();

        DocumentFolderTree tree = DocumentFolderTree.fromFlatFolders(List.of(
                new FolderEntry(l1, "Khóa 2023", null, List.of(doc1)),
                new FolderEntry(l2, "Chương trình đào tạo", l1, List.of(doc1, doc2)),
                new FolderEntry(l3, "CNTT", l2, List.of(doc3))
        ));

        FolderComposite root = tree.requireFolder(l1);
        assertThat(root.getName()).isEqualTo("Khóa 2023");
        assertThat(root.getSubFolders()).hasSize(1);
        assertThat(root.getDirectDocumentIds()).containsExactly(doc1);

        // doc1 xuất hiện ở cả l1 và l2 nhưng đếm tổng nhánh duy nhất là 3 tài liệu
        assertThat(tree.countDocumentsInBranch(l1)).isEqualTo(3);
        assertThat(tree.collectDocumentIdsInBranch(l1)).containsExactlyInAnyOrder(doc1, doc2, doc3);
        assertThat(tree.countDocumentsInBranch(l3)).isEqualTo(1);
    }

    @Test
    void validateCreateAndRename_enforcesFiveLevelDepthAndUniqueSiblingNames() {
        UUID l1 = UUID.randomUUID();
        UUID l2 = UUID.randomUUID();
        UUID l3 = UUID.randomUUID();
        UUID l4 = UUID.randomUUID();
        UUID l5 = UUID.randomUUID();

        DocumentFolderTree tree = DocumentFolderTree.fromFlatFolders(List.of(
                new FolderEntry(l1, "Học vụ", null, List.of()),
                new FolderEntry(l2, "Cảnh báo học vụ", l1, List.of()),
                new FolderEntry(l3, "2026", l2, List.of()),
                new FolderEntry(l4, "Học kỳ 1", l3, List.of()),
                new FolderEntry(l5, "Biểu mẫu", l4, List.of())
        ));

        // Tạo lại folderId đã tồn tại là idempotent (trả về empty)
        assertThat(tree.validateCreate(l1, null, "Học vụ")).isEmpty();

        // Chặn tạo cấp thứ 6
        assertThatThrownBy(() -> tree.validateCreate(UUID.randomUUID(), l5, "Quá giới hạn"))
                .isInstanceOf(IllegalArgumentException.class);

        // Chặn trùng tên cùng cấp không phân biệt hoa thường
        assertThatThrownBy(() -> tree.validateCreate(UUID.randomUUID(), null, "học vụ"))
                .isInstanceOf(IllegalStateException.class);

        // Cho phép tạo cấp 5 dưới l4 khi tên khác
        UUID otherL5 = UUID.randomUUID();
        DocumentFolderTree.ValidatedCreate created = tree.validateCreate(otherL5, l4, "  Quyết định  ").orElseThrow();
        assertThat(created.name()).isEqualTo("Quyết định");
        assertThat(created.parentId()).isEqualTo(l4);

        // Đổi tên l5 hợp lệ
        assertThat(tree.validateRename(l5, "  Biểu mẫu mới  ")).isEqualTo("Biểu mẫu mới");
    }

    @Test
    void visibleFoldersAndSelection_filterNestedCompositeAndRejectUnavailableDocs() {
        UUID visibleDoc = UUID.randomUUID();
        UUID childVisibleDoc = UUID.randomUUID();
        UUID hiddenDraft = UUID.randomUUID();
        UUID folderId = UUID.randomUUID();
        UUID childFolderId = UUID.randomUUID();
        UUID missingParentChild = UUID.randomUUID();

        DocumentFolderTree tree = DocumentFolderTree.fromFlatFolders(List.of(
                new FolderEntry(folderId, "Khóa 2023", null, List.of(hiddenDraft, visibleDoc)),
                new FolderEntry(childFolderId, "Quy chế", folderId, List.of(hiddenDraft, childVisibleDoc)),
                new FolderEntry(missingParentChild, "Mồ côi", UUID.randomUUID(), List.of())
        ));

        List<FolderComposite> visible = tree.visibleFolders(Set.of(visibleDoc, childVisibleDoc));
        assertThat(visible).hasSize(3);
        assertThat(visible.get(0).getDirectDocumentIds()).containsExactly(visibleDoc);
        assertThat(visible.get(1).getId()).isEqualTo(childFolderId);
        assertThat(visible.get(1).getDirectDocumentIds()).containsExactly(childVisibleDoc);
        assertThat(visible.get(2).getId()).isEqualTo(missingParentChild);
        assertThat(visible.get(2).getParentId()).isNull();

        assertThat(tree.validateDocumentSelection(folderId, List.of(visibleDoc, visibleDoc), Set.of(visibleDoc)))
                .containsExactly(visibleDoc);

        assertThatThrownBy(() -> tree.validateDocumentSelection(folderId, List.of(hiddenDraft), Set.of(visibleDoc)))
                .isInstanceOf(NoSuchElementException.class);
    }
}

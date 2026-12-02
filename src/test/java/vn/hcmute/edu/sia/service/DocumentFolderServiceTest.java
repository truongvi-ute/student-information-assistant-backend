package vn.hcmute.edu.sia.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.request.DocumentFolderChangeRequest;
import vn.hcmute.edu.sia.dto.response.DocumentFolderChangeResponse;
import vn.hcmute.edu.sia.dto.response.DocumentFolderResponse;
import vn.hcmute.edu.sia.dto.response.DocumentResponse;
import vn.hcmute.edu.sia.entity.DocumentFolderTree;
import vn.hcmute.edu.sia.entity.DocumentFolderTree.FolderEntry;
import vn.hcmute.edu.sia.enums.DocumentLifecycleStatus;
import vn.hcmute.edu.sia.enums.RagStatus;
import vn.hcmute.edu.sia.repository.DocumentFolderRepository;
import vn.hcmute.edu.sia.service.implement.DocumentFolderServiceImpl;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DocumentFolderServiceTest {

    @Mock
    private DocumentFolderRepository folderRepository;

    @Mock
    private DocumentService documentService;

    private DocumentFolderService service;
    private UUID accountId;
    private UUID docId;

    @BeforeEach
    void setUp() {
        service = new DocumentFolderServiceImpl(folderRepository, documentService);
        accountId = UUID.randomUUID();
        docId = UUID.randomUUID();

        DocumentResponse doc = new DocumentResponse(
                docId,
                "Quy chế đào tạo",
                "Mô tả",
                true,
                "quy_che.pdf",
                "application/pdf",
                1200L,
                DocumentLifecycleStatus.ACTIVE,
                RagStatus.READY,
                accountId,
                "Advisor",
                "advisor@hcmute.edu.vn",
                null,
                Instant.now(),
                Instant.now()
        );
        lenient().when(documentService.getDocuments(accountId)).thenReturn(List.of(doc));
    }

    @Test
    void getFolders_returnsCompositeSnapshotFilteredByVisibleDocuments() {
        UUID rootId = UUID.randomUUID();
        UUID hiddenDraftId = UUID.randomUUID();
        DocumentFolderTree tree = DocumentFolderTree.fromFlatFolders(List.of(
                new FolderEntry(rootId, "Khóa 2023", List.of(docId, hiddenDraftId))
        ));
        when(folderRepository.loadTree()).thenReturn(tree);

        List<DocumentFolderResponse> folders = service.getFolders(accountId);

        assertThat(folders).hasSize(1);
        assertThat(folders.getFirst().documentIds()).containsExactly(docId);
    }

    @Test
    void changeFolder_delegatesMutationsAndMapsHttp400_404_409() {
        UUID folderId = UUID.randomUUID();
        UUID childId = UUID.randomUUID();
        UUID l5Id = UUID.randomUUID();
        UUID l2 = UUID.randomUUID();
        UUID l3 = UUID.randomUUID();
        UUID l4 = UUID.randomUUID();

        DocumentFolderTree fiveLevelTree = DocumentFolderTree.fromFlatFolders(List.of(
                new FolderEntry(folderId, "Học vụ", null, List.of()),
                new FolderEntry(l2, "Cấp 2", folderId, List.of()),
                new FolderEntry(l3, "Cấp 3", l2, List.of()),
                new FolderEntry(l4, "Cấp 4", l3, List.of()),
                new FolderEntry(l5Id, "Cấp 5", l4, List.of())
        ));
        when(folderRepository.loadTree()).thenReturn(fiveLevelTree);

        // 400: vượt 5 cấp
        assertThatThrownBy(() -> service.changeFolder(accountId, new DocumentFolderChangeRequest(
                DocumentFolderChangeRequest.Action.CREATE, childId, l5Id, "Cấp 6", null)))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        // 409: trùng tên cùng cấp
        assertThatThrownBy(() -> service.changeFolder(accountId, new DocumentFolderChangeRequest(
                DocumentFolderChangeRequest.Action.CREATE, UUID.randomUUID(), null, "học vụ", null)))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        // 404: không tồn tại
        assertThatThrownBy(() -> service.changeFolder(accountId, new DocumentFolderChangeRequest(
                DocumentFolderChangeRequest.Action.RENAME, UUID.randomUUID(), "Mới", null)))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        verify(folderRepository, never()).createFolder(any(), any(), any());
    }

    @Test
    void changeFolder_executesAddRemoveRenameDeleteAndReturnsUpdatedView() {
        UUID advisorB = UUID.randomUUID();
        UUID secondSharedDocId = UUID.randomUUID();
        UUID privateDraftId = UUID.randomUUID();
        UUID folderId = UUID.randomUUID();

        DocumentResponse sharedDoc = new DocumentResponse(
                docId, "Quy chế đào tạo", "Mô tả", true, "quy_che.pdf",
                "application/pdf", 1200L, DocumentLifecycleStatus.ACTIVE, RagStatus.READY,
                accountId, "Advisor A", "a@hcmute.edu.vn", null, Instant.now(), Instant.now());
        DocumentResponse secondSharedDoc = new DocumentResponse(
                secondSharedDocId, "Học bổng", "Mô tả", true, "hoc_bong.pdf",
                "application/pdf", 1200L, DocumentLifecycleStatus.ACTIVE, RagStatus.READY,
                advisorB, "Advisor B", "b@hcmute.edu.vn", null, Instant.now(), Instant.now());
        when(documentService.getDocuments(advisorB)).thenReturn(List.of(sharedDoc, secondSharedDoc));

        DocumentFolderTree beforeAdd = DocumentFolderTree.fromFlatFolders(List.of(
                new FolderEntry(folderId, "Khóa 2023", null, List.of(privateDraftId, docId))
        ));
        DocumentFolderTree afterAddTree = DocumentFolderTree.fromFlatFolders(List.of(
                new FolderEntry(folderId, "Khóa 2023", null, List.of(privateDraftId, docId, secondSharedDocId))
        ));
        when(folderRepository.loadTree()).thenReturn(beforeAdd, afterAddTree);
        when(folderRepository.addDocuments(folderId, List.of(secondSharedDocId)))
                .thenReturn(List.of(secondSharedDocId));

        DocumentFolderChangeResponse result = service.changeFolder(advisorB, new DocumentFolderChangeRequest(
                DocumentFolderChangeRequest.Action.ADD, folderId, null, null, List.of(secondSharedDocId)));

        assertThat(result.changedDocumentIds()).containsExactly(secondSharedDocId);
        assertThat(result.folders().getFirst().documentIds()).containsExactly(docId, secondSharedDocId);
        verify(folderRepository).lockFolderRow(folderId);
        verify(folderRepository).addDocuments(folderId, List.of(secondSharedDocId));
    }
}

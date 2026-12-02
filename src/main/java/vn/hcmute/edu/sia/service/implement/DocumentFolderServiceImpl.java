package vn.hcmute.edu.sia.service.implement;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.request.DocumentFolderChangeRequest;
import vn.hcmute.edu.sia.dto.response.DocumentFolderChangeResponse;
import vn.hcmute.edu.sia.dto.response.DocumentFolderResponse;
import vn.hcmute.edu.sia.dto.response.DocumentResponse;
import vn.hcmute.edu.sia.entity.DocumentFolderTree;
import vn.hcmute.edu.sia.repository.DocumentFolderRepository;
import vn.hcmute.edu.sia.service.DocumentFolderService;
import vn.hcmute.edu.sia.service.DocumentService;

/**
 * Cài đặt điều phối quyền hiển thị tài liệu và giao dịch cập nhật cây thư mục trên PostgreSQL.
 */
@Service
@RequiredArgsConstructor
public class DocumentFolderServiceImpl implements DocumentFolderService {

    private final DocumentFolderRepository folderRepository;
    private final DocumentService documentService;

    @Override
    @Transactional(readOnly = true)
    public List<DocumentFolderResponse> getFolders(UUID accountId) {
        return toVisibleResponses(folderRepository.loadTree(), visibleDocumentIds(accountId));
    }

    @Override
    @Transactional
    public DocumentFolderChangeResponse changeFolder(UUID accountId, DocumentFolderChangeRequest change) {
        if (change == null || change.action() == null || change.folderId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Folder and action are required");
        }

        Set<UUID> visibleIds = visibleDocumentIds(accountId);
        List<UUID> changedIds = applyChange(change, visibleIds);
        List<DocumentFolderResponse> updatedFolders = toVisibleResponses(folderRepository.loadTree(), visibleIds);
        return new DocumentFolderChangeResponse(updatedFolders, changedIds);
    }

    private List<UUID> applyChange(DocumentFolderChangeRequest change, Set<UUID> visibleIds) {
        try {
            if (change.action() == DocumentFolderChangeRequest.Action.CREATE && change.parentId() != null) {
                folderRepository.lockFolderRow(change.parentId());
            } else if (change.action() != DocumentFolderChangeRequest.Action.CREATE) {
                folderRepository.lockFolderRow(change.folderId());
            }

            DocumentFolderTree tree = folderRepository.loadTree();
            return switch (change.action()) {
                case CREATE -> {
                    Optional<DocumentFolderTree.ValidatedCreate> validated =
                            tree.validateCreate(change.folderId(), change.parentId(), change.name());
                    validated.ifPresent(v -> folderRepository.createFolder(v.folderId(), v.parentId(), v.name()));
                    yield List.of();
                }
                case RENAME -> {
                    String normalizedName = tree.validateRename(change.folderId(), change.name());
                    folderRepository.renameFolder(change.folderId(), normalizedName);
                    yield List.of();
                }
                case DELETE -> {
                    tree.requireFolder(change.folderId());
                    folderRepository.deleteFolder(change.folderId());
                    yield List.of();
                }
                case ADD -> {
                    List<UUID> validatedIds =
                            tree.validateDocumentSelection(change.folderId(), change.documentIds(), visibleIds);
                    yield folderRepository.addDocuments(change.folderId(), validatedIds);
                }
                case REMOVE -> {
                    List<UUID> validatedIds =
                            tree.validateDocumentSelection(change.folderId(), change.documentIds(), visibleIds);
                    yield folderRepository.removeDocuments(change.folderId(), validatedIds);
                }
            };
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage(), exception);
        } catch (NoSuchElementException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, exception.getMessage(), exception);
        } catch (IllegalStateException exception) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, exception.getMessage(), exception);
        }
    }

    private List<DocumentFolderResponse> toVisibleResponses(DocumentFolderTree tree, Set<UUID> visibleIds) {
        return tree.visibleFolders(visibleIds).stream()
                .map(DocumentFolderResponse::from)
                .toList();
    }

    private Set<UUID> visibleDocumentIds(UUID accountId) {
        return documentService.getDocuments(accountId).stream()
                .map(DocumentResponse::documentId)
                .collect(Collectors.toSet());
    }
}

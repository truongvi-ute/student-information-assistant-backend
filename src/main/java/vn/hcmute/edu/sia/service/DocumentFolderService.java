package vn.hcmute.edu.sia.service;

import java.util.List;
import java.util.UUID;
import vn.hcmute.edu.sia.dto.request.DocumentFolderChangeRequest;
import vn.hcmute.edu.sia.dto.response.DocumentFolderChangeResponse;
import vn.hcmute.edu.sia.dto.response.DocumentFolderResponse;

/**
 * Service quản lý cây thư mục tài liệu 5 cấp dùng chung giữa Admin và Tư vấn viên.
 */
public interface DocumentFolderService {

    List<DocumentFolderResponse> getFolders(UUID accountId);

    DocumentFolderChangeResponse changeFolder(UUID accountId, DocumentFolderChangeRequest change);
}

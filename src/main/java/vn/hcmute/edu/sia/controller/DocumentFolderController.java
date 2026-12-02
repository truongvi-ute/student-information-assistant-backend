package vn.hcmute.edu.sia.controller;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import vn.hcmute.edu.sia.dto.request.DocumentFolderChangeRequest;
import vn.hcmute.edu.sia.dto.response.DocumentFolderChangeResponse;
import vn.hcmute.edu.sia.dto.response.DocumentFolderResponse;
import vn.hcmute.edu.sia.security.AccountPrincipal;
import vn.hcmute.edu.sia.service.DocumentFolderService;

@RestController
@RequestMapping("/api/document-folders")
@PreAuthorize("hasAnyRole('ADVISOR', 'ADMIN')")
@RequiredArgsConstructor
public class DocumentFolderController {
    private final DocumentFolderService documentFolderService;

    @GetMapping
    public List<DocumentFolderResponse> getFolders(@AuthenticationPrincipal AccountPrincipal principal) {
        return documentFolderService.getFolders(principal.getAccountId());
    }

    @PatchMapping
    public DocumentFolderChangeResponse changeFolder(
            @AuthenticationPrincipal AccountPrincipal principal,
            @RequestBody DocumentFolderChangeRequest change
    ) {
        return documentFolderService.changeFolder(principal.getAccountId(), change);
    }
}

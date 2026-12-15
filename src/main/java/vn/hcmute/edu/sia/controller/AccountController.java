package vn.hcmute.edu.sia.controller;

import java.util.UUID;

import lombok.RequiredArgsConstructor;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.internal.AvatarFile;
import vn.hcmute.edu.sia.dto.response.AccountProfileResponse;
import vn.hcmute.edu.sia.security.AccountPrincipal;
import vn.hcmute.edu.sia.service.AccountService;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class AccountController {

    private final AccountService accountService;

    @GetMapping("/me")
    public AccountProfileResponse getMyProfile(
            @AuthenticationPrincipal AccountPrincipal principal
    ) {
        if (principal == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }

        return accountService.getMyProfile(principal.getAccountId());
    }

    @PutMapping(value = "/me/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateMyAvatar(
            @AuthenticationPrincipal AccountPrincipal principal,
            @RequestParam("file") MultipartFile file
    ) {
        accountService.updateAvatar(principal.getAccountId(), file);
    }

    @DeleteMapping("/me/avatar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMyAvatar(@AuthenticationPrincipal AccountPrincipal principal) {
        accountService.deleteAvatar(principal.getAccountId());
    }

    @GetMapping("/{accountId}/avatar")
    public ResponseEntity<byte[]> getAvatar(
            @AuthenticationPrincipal AccountPrincipal principal,
            @PathVariable UUID accountId
    ) {
        AvatarFile avatar = accountService.getAvatar(principal.getAccountId(), accountId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(avatar.mimeType()))
                .body(avatar.content());
    }
}

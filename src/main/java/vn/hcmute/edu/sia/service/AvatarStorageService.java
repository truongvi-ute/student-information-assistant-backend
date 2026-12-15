package vn.hcmute.edu.sia.service;

import java.util.UUID;

import vn.hcmute.edu.sia.dto.internal.AvatarFile;

public interface AvatarStorageService {
    void store(UUID accountId, AvatarFile avatar);

    AvatarFile load(UUID accountId);

    void delete(UUID accountId);
}

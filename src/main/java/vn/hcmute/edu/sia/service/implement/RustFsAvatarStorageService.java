package vn.hcmute.edu.sia.service.implement;

import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import vn.hcmute.edu.sia.dto.internal.AvatarFile;
import vn.hcmute.edu.sia.service.AvatarStorageService;

@Service
@RequiredArgsConstructor
public class RustFsAvatarStorageService implements AvatarStorageService {
    private final S3Client s3Client;
    private final RustFsBucket bucket;

    @Override
    public void store(UUID accountId, AvatarFile avatar) {
        try {
            bucket.ensureExists();
            PutObjectRequest request = PutObjectRequest.builder()
                    .bucket(bucket.name())
                    .key("avatars/" + accountId)
                    .contentType(avatar.mimeType())
                    .build();
            s3Client.putObject(request, RequestBody.fromBytes(avatar.content()));
        } catch (SdkException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public AvatarFile load(UUID accountId) {
        try {
            bucket.ensureExists();
            var object = s3Client.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(bucket.name()).key("avatars/" + accountId).build());
            return new AvatarFile(object.response().contentType(), object.asByteArray());
        } catch (NoSuchKeyException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Avatar not found", exception);
        } catch (SdkException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public void delete(UUID accountId) {
        try {
            bucket.ensureExists();
            s3Client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(bucket.name()).key("avatars/" + accountId).build());
        } catch (SdkException exception) {
            throw unavailable(exception);
        }
    }

    private ResponseStatusException unavailable(SdkException exception) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Avatar storage is unavailable", exception);
    }
}

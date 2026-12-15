package vn.hcmute.edu.sia.service;

import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import vn.hcmute.edu.sia.dto.internal.AvatarFile;
import vn.hcmute.edu.sia.service.implement.RustFsAvatarStorageService;
import vn.hcmute.edu.sia.service.implement.RustFsBucket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class RustFsAvatarStorageServiceTest {
    private final S3Client client = mock(S3Client.class);
    private final AvatarStorageService storage = new RustFsAvatarStorageService(client, new RustFsBucket(client, "test"));
    private final UUID id = UUID.randomUUID();

    @Test
    void bucketConflictRequiresAccessBeforeSavingAndRetriesAfterDenial() {
        when(client.headBucket(Mockito.<Consumer<HeadBucketRequest.Builder>>any()))
                .thenThrow(S3Exception.builder().statusCode(404).build())
                .thenThrow(S3Exception.builder().statusCode(403).build())
                .thenReturn(null);
        when(client.createBucket(Mockito.<Consumer<CreateBucketRequest.Builder>>any()))
                .thenThrow(S3Exception.builder().statusCode(409).build());
        var file = new AvatarFile("image/png", new byte[] {1});

        assertThatThrownBy(() -> storage.store(id, file))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        verify(client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));

        storage.store(id, file);
        verify(client, times(3)).headBucket(Mockito.<Consumer<HeadBucketRequest.Builder>>any());
        verify(client).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void failedReplacementNeverDeletesExistingKey() {
        doThrow(SdkClientException.create("offline")).when(client)
                .putObject(any(PutObjectRequest.class), any(RequestBody.class));
        var file = new AvatarFile("image/png", new byte[] {1});
        assertThatThrownBy(() -> storage.store(id, file))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        var request = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(client).putObject(request.capture(), any(RequestBody.class));
        assertThat(request.getValue().key()).isEqualTo("avatars/" + id);
        assertThat(request.getValue().contentType()).isEqualTo("image/png");
        verify(client, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void missingKeyAndStorageFailureHaveDifferentStatuses() {
        doThrow(NoSuchKeyException.builder().statusCode(404).build())
                .doThrow(SdkClientException.create("offline"))
                .when(client).getObjectAsBytes(any(GetObjectRequest.class));
        assertThatThrownBy(() -> storage.load(id))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> storage.load(id))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }
}

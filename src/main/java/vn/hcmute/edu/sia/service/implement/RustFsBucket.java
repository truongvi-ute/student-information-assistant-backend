package vn.hcmute.edu.sia.service.implement;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.S3Exception;

@Component
public class RustFsBucket {
    private final S3Client s3Client;
    private final String name;
    private boolean ready;

    public RustFsBucket(S3Client s3Client, @Value("${app.storage.rustfs.bucket}") String name) {
        this.s3Client = s3Client;
        this.name = name;
    }

    String name() {
        return name;
    }

    synchronized void ensureExists() {
        if (ready) {
            return;
        }
        try {
            s3Client.headBucket(request -> request.bucket(name));
        } catch (S3Exception exception) {
            if (exception.statusCode() != 404) {
                throw exception;
            }
            try {
                s3Client.createBucket(request -> request.bucket(name));
            } catch (S3Exception creationError) {
                if (creationError.statusCode() != 409) {
                    throw creationError;
                }
                s3Client.headBucket(request -> request.bucket(name));
            }
        }
        ready = true;
    }
}

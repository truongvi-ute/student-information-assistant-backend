package vn.hcmute.edu.sia.dto.response;

import java.time.Instant;
import java.util.UUID;

import vn.hcmute.edu.sia.entity.Document;

public record PublicDocumentResponse(
        UUID documentId,
        String title,
        String description,
        String originalFilename,
        String mimeType,
        long sizeBytes,
        Instant updatedAt
) {
    public static PublicDocumentResponse from(Document document) {
        return new PublicDocumentResponse(
                document.getId(),
                document.getTitle(),
                document.getDescription(),
                document.getOriginalFilename(),
                document.getMimeType(),
                document.getSizeBytes(),
                document.getUpdatedAt() != null ? document.getUpdatedAt() : document.getCreatedAt()
        );
    }
}

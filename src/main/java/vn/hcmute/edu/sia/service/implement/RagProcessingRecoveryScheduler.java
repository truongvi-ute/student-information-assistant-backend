package vn.hcmute.edu.sia.service.implement;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.hcmute.edu.sia.entity.Document;
import vn.hcmute.edu.sia.repository.DocumentRepository;
import vn.hcmute.edu.sia.service.DocumentRagStatusService;

@Component
@ConditionalOnProperty(name = "app.ai-service.recovery.enabled", havingValue = "true", matchIfMissing = true)
public class RagProcessingRecoveryScheduler {

    private static final Logger LOGGER = LoggerFactory.getLogger(RagProcessingRecoveryScheduler.class);

    private final DocumentRepository documentRepository;
    private final DocumentRagStatusService documentRagStatusService;
    private final long timeoutMinutes;

    public RagProcessingRecoveryScheduler(
            DocumentRepository documentRepository,
            DocumentRagStatusService documentRagStatusService,
            @Value("${app.ai-service.recovery.timeout-minutes:20}") long timeoutMinutes
    ) {
        this.documentRepository = documentRepository;
        this.documentRagStatusService = documentRagStatusService;
        this.timeoutMinutes = Math.max(1L, timeoutMinutes);
    }

    @Scheduled(fixedDelayString = "${app.ai-service.recovery.poll-interval-ms:300000}")
    public void recoverStaleProcessingDocuments() {
        Instant cutoff = Instant.now().minus(Duration.ofMinutes(timeoutMinutes));
        List<Document> staleDocuments = documentRepository.findStaleProcessingDocuments(cutoff);
        if (staleDocuments.isEmpty()) {
            return;
        }

        LOGGER.warn(
                "Found {} stale PROCESSING document(s) older than {} minute(s); marking as FAILED for recovery.",
                staleDocuments.size(),
                timeoutMinutes
        );
        for (Document doc : staleDocuments) {
            try {
                documentRagStatusService.markFailed(doc.getId(), doc.getRagAttemptId());
            } catch (RuntimeException exception) {
                LOGGER.warn(
                        "Could not recover stale PROCESSING document {}: {}",
                        doc.getId(),
                        exception.getMessage(),
                        exception
                );
            }
        }
    }
}

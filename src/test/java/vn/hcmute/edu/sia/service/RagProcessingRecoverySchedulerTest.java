package vn.hcmute.edu.sia.service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import vn.hcmute.edu.sia.entity.Document;
import vn.hcmute.edu.sia.repository.DocumentRepository;
import vn.hcmute.edu.sia.service.implement.RagProcessingRecoveryScheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RagProcessingRecoverySchedulerTest {

    @Mock
    private DocumentRepository documentRepository;

    @Mock
    private DocumentRagStatusService documentRagStatusService;

    @Test
    void recoverStaleProcessingDocuments_DoesNothingWhenNoStaleDocumentsFound() {
        RagProcessingRecoveryScheduler scheduler = new RagProcessingRecoveryScheduler(
                documentRepository,
                documentRagStatusService,
                20L
        );
        when(documentRepository.findStaleProcessingDocuments(any(Instant.class))).thenReturn(List.of());

        scheduler.recoverStaleProcessingDocuments();

        verifyNoInteractions(documentRagStatusService);
    }

    @Test
    void recoverStaleProcessingDocuments_MarksStaleDocumentsFailedWithCutoffAndAttemptId() {
        RagProcessingRecoveryScheduler scheduler = new RagProcessingRecoveryScheduler(
                documentRepository,
                documentRagStatusService,
                20L
        );
        UUID docId1 = UUID.randomUUID();
        UUID attemptId1 = UUID.randomUUID();
        Document docWithAttempt = mock(Document.class);
        when(docWithAttempt.getId()).thenReturn(docId1);
        when(docWithAttempt.getRagAttemptId()).thenReturn(attemptId1);

        UUID docId2 = UUID.randomUUID();
        Document legacyDocWithoutAttempt = mock(Document.class);
        when(legacyDocWithoutAttempt.getId()).thenReturn(docId2);
        when(legacyDocWithoutAttempt.getRagAttemptId()).thenReturn(null);

        when(documentRepository.findStaleProcessingDocuments(any(Instant.class)))
                .thenReturn(List.of(docWithAttempt, legacyDocWithoutAttempt));

        Instant before = Instant.now();
        scheduler.recoverStaleProcessingDocuments();
        Instant after = Instant.now();

        ArgumentCaptor<Instant> cutoffCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(documentRepository).findStaleProcessingDocuments(cutoffCaptor.capture());
        assertThat(cutoffCaptor.getValue())
                .isBetween(before.minus(Duration.ofMinutes(20)), after.minus(Duration.ofMinutes(20)));
        verify(documentRagStatusService).markFailed(docId1, attemptId1);
        verify(documentRagStatusService).markFailed(docId2, null);
    }

    @Test
    void recoverStaleProcessingDocuments_ContinuesWhenOneDocumentFailsRecovery() {
        RagProcessingRecoveryScheduler scheduler = new RagProcessingRecoveryScheduler(
                documentRepository,
                documentRagStatusService,
                20L
        );
        UUID docId1 = UUID.randomUUID();
        UUID attemptId1 = UUID.randomUUID();
        Document failingDoc = mock(Document.class);
        when(failingDoc.getId()).thenReturn(docId1);
        when(failingDoc.getRagAttemptId()).thenReturn(attemptId1);

        UUID docId2 = UUID.randomUUID();
        UUID attemptId2 = UUID.randomUUID();
        Document secondDoc = mock(Document.class);
        when(secondDoc.getId()).thenReturn(docId2);
        when(secondDoc.getRagAttemptId()).thenReturn(attemptId2);

        when(documentRepository.findStaleProcessingDocuments(any(Instant.class)))
                .thenReturn(List.of(failingDoc, secondDoc));
        doThrow(new RuntimeException("DB lock timeout"))
                .when(documentRagStatusService).markFailed(docId1, attemptId1);

        scheduler.recoverStaleProcessingDocuments();

        verify(documentRagStatusService).markFailed(docId1, attemptId1);
        verify(documentRagStatusService).markFailed(docId2, attemptId2);
    }

    @Test
    void recoverStaleProcessingDocuments_ClampsNonPositiveTimeoutToOneMinute() {
        RagProcessingRecoveryScheduler scheduler = new RagProcessingRecoveryScheduler(
                documentRepository,
                documentRagStatusService,
                0L
        );
        when(documentRepository.findStaleProcessingDocuments(any(Instant.class))).thenReturn(List.of());

        Instant before = Instant.now();
        scheduler.recoverStaleProcessingDocuments();
        Instant after = Instant.now();

        ArgumentCaptor<Instant> cutoffCaptor = ArgumentCaptor.forClass(Instant.class);
        verify(documentRepository).findStaleProcessingDocuments(cutoffCaptor.capture());
        assertThat(cutoffCaptor.getValue())
                .isBetween(before.minus(Duration.ofMinutes(1)), after.minus(Duration.ofMinutes(1)));
    }
}

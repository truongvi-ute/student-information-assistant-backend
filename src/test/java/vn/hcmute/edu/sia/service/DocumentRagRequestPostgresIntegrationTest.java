package vn.hcmute.edu.sia.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.sql.DataSource;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.s3.S3Client;
import vn.hcmute.edu.sia.dto.internal.AiServiceIngestRequest;
import vn.hcmute.edu.sia.dto.internal.AiServiceIngestResponse;
import vn.hcmute.edu.sia.dto.internal.StoredDocumentFile;
import vn.hcmute.edu.sia.dto.request.CreateDocumentUpdateRequest;
import vn.hcmute.edu.sia.dto.request.DocumentFolderChangeRequest;
import vn.hcmute.edu.sia.dto.request.UploadDocumentRequest;
import vn.hcmute.edu.sia.dto.response.DocumentFolderChangeResponse;
import vn.hcmute.edu.sia.dto.response.DocumentRagRequestResponse;
import vn.hcmute.edu.sia.entity.Account;
import vn.hcmute.edu.sia.entity.Document;
import vn.hcmute.edu.sia.entity.DocumentRagRequest;
import vn.hcmute.edu.sia.enums.AccountAccessStatus;
import vn.hcmute.edu.sia.enums.AccountRole;
import vn.hcmute.edu.sia.enums.DocumentLifecycleStatus;
import vn.hcmute.edu.sia.enums.DocumentRequestStatus;
import vn.hcmute.edu.sia.enums.DocumentRequestType;
import vn.hcmute.edu.sia.enums.NotificationType;
import vn.hcmute.edu.sia.enums.RagStatus;
import vn.hcmute.edu.sia.exception.GlobalExceptionHandler;
import vn.hcmute.edu.sia.exception.DuplicateDocumentException;
import vn.hcmute.edu.sia.repository.AccountRepository;
import vn.hcmute.edu.sia.repository.DocumentRagRequestRepository;
import vn.hcmute.edu.sia.repository.DocumentRepository;
import vn.hcmute.edu.sia.service.implement.RustFsBucket;
import vn.hcmute.edu.sia.service.implement.RustFsDocumentStorageService;
import vn.hcmute.edu.sia.validation.DocumentUploadValidator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(PostgresTestSchemaExtension.class)
@SpringBootTest
class DocumentRagRequestPostgresIntegrationTest {

    private static final String ONE_PENDING_INDEX_NAME = "uq_document_rag_requests_one_pending";
    private static final byte[] SAMPLE_PDF_BYTES = createSamplePdfBytes("Sample valid PDF content");
    private static final byte[] BLANK_PDF_BYTES = createSamplePdfBytes(null);
    private static final String DOCX_MIME =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    @DynamicPropertySource
    static void registerPostgresTestSchema(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestSchemaExtension::getSchemaUrl);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
        registry.add("spring.datasource.username", PostgresTestSchemaExtension::getUsername);
        registry.add("spring.datasource.password", PostgresTestSchemaExtension::getPassword);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Autowired private DataSource dataSource;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private AccountRepository accountRepository;
    @Autowired private DocumentRepository documentRepository;
    @Autowired private DocumentRagRequestRepository requestRepository;
    @Autowired private DocumentRagRequestService requestService;
    @Autowired private NotificationService notifications;
    @Autowired private DocumentService documentService;
    @Autowired private DocumentFolderService folderService;
    @Autowired private DocumentRagStatusService ragStatusService;
    @Autowired private WebApplicationContext context;
    @Autowired private RefreshTokenService tokens;

    @MockitoBean private DocumentStorageService documentStorageService;
    @MockitoBean private AiServiceClient aiServiceClient;

    private Account advisor;
    private Account otherAdvisor;
    private Account admin;
    private Account student;

    @BeforeEach
    void setUp() {
        assertIsolatedTestSchema();

        jdbcTemplate.update("DELETE FROM document_folders");
        requestRepository.deleteAll();
        documentRepository.deleteAll();
        accountRepository.deleteAll();

        advisor = accountRepository.save(new Account(
                "Advisor Owner",
                "owner@hcmute.edu.vn",
                "hash",
                AccountRole.ADVISOR,
                AccountAccessStatus.ACTIVE,
                false
        ));
        otherAdvisor = accountRepository.save(new Account(
                "Other Advisor",
                "other@hcmute.edu.vn",
                "hash",
                AccountRole.ADVISOR,
                AccountAccessStatus.ACTIVE,
                false
        ));
        admin = accountRepository.save(new Account(
                "Admin Reviewer",
                "admin@hcmute.edu.vn",
                "hash",
                AccountRole.ADMIN,
                AccountAccessStatus.ACTIVE,
                false
        ));
        student = accountRepository.save(new Account(
                "Student Reader",
                "student@hcmute.edu.vn",
                "hash",
                AccountRole.STUDENT,
                AccountAccessStatus.ACTIVE,
                false
        ));
    }

    @Test
    void urlRewritingOverridesExistingCurrentSchemaParameter() {
        String testSchema = "sia_test_it_12345678";

        String noParams = "jdbc:postgresql://localhost:5433/sia_db";
        assertThat(PostgresTestSchemaExtension.stripSchemaParam(noParams)).isEqualTo(noParams);
        assertThat(PostgresTestSchemaExtension.withSchemaParam(noParams, testSchema))
                .isEqualTo("jdbc:postgresql://localhost:5433/sia_db?currentSchema=" + testSchema);

        String onlyPublic = "jdbc:postgresql://localhost:5433/sia_db?currentSchema=public";
        assertThat(PostgresTestSchemaExtension.stripSchemaParam(onlyPublic)).isEqualTo(noParams);
        assertThat(PostgresTestSchemaExtension.withSchemaParam(onlyPublic, testSchema))
                .isEqualTo("jdbc:postgresql://localhost:5433/sia_db?currentSchema=" + testSchema)
                .doesNotContain("currentSchema=public");

        String publicFirst = "jdbc:postgresql://localhost:5433/sia_db?currentSchema=public&sslmode=disable";
        assertThat(PostgresTestSchemaExtension.stripSchemaParam(publicFirst))
                .isEqualTo("jdbc:postgresql://localhost:5433/sia_db?sslmode=disable");
        assertThat(PostgresTestSchemaExtension.withSchemaParam(publicFirst, testSchema))
                .isEqualTo("jdbc:postgresql://localhost:5433/sia_db?sslmode=disable&currentSchema=" + testSchema)
                .doesNotContain("currentSchema=public");

        String publicLast = "jdbc:postgresql://localhost:5433/sia_db?sslmode=disable&currentSchema=public";
        assertThat(PostgresTestSchemaExtension.stripSchemaParam(publicLast))
                .isEqualTo("jdbc:postgresql://localhost:5433/sia_db?sslmode=disable");
        assertThat(PostgresTestSchemaExtension.withSchemaParam(publicLast, testSchema))
                .isEqualTo("jdbc:postgresql://localhost:5433/sia_db?sslmode=disable&currentSchema=" + testSchema)
                .doesNotContain("currentSchema=public");
    }

    @Test
    void partialUniqueIndexFromSchemaSqlEnforcesSinglePendingAndAllowsHistory() throws Exception {
        String indexDef = null;
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT indexdef FROM pg_indexes WHERE schemaname = current_schema() "
                             + "AND tablename = 'document_rag_requests' "
                             + "AND indexname = '" + ONE_PENDING_INDEX_NAME + "'")) {
            if (rs.next()) {
                indexDef = rs.getString(1);
            }
        }

        assertThat(indexDef).isNotNull();
        String lower = indexDef.toLowerCase(Locale.ROOT);
        assertThat(lower)
                .contains("create unique index")
                .contains("(document_id)")
                .contains("where")
                .contains("status");
        assertThat(indexDef)
                .contains("'PENDING'")
                .doesNotContain("<>")
                .doesNotContain("!=");

        Document doc = createActiveDocument("Kiểm tra ràng buộc", "Mô tả", true);
        UUID rejectedId = requestService.createDeleteRequest(advisor.getId(), doc.getId());
        requestService.rejectRequest(admin.getId(), rejectedId, "Chưa thu hồi");

        UUID secondPendingId = requestService.createDeleteRequest(advisor.getId(), doc.getId());
        assertThat(secondPendingId).isNotNull();

        assertThatThrownBy(() -> {
            try (Connection conn = dataSource.getConnection();
                 Statement stmt = conn.createStatement()) {
                stmt.executeUpdate(
                        "INSERT INTO document_rag_requests "
                                + "(document_rag_request_id, document_id, requested_by_advisor_id, request_type, status) "
                                + "VALUES ('" + UUID.randomUUID() + "', '" + doc.getId() + "', '" + advisor.getId() + "', 'UPDATE', 'PENDING')"
                );
            }
        }).hasMessageContaining(ONE_PENDING_INDEX_NAME);
    }

    @Test
    void adminAndOtherAdvisorCannotEditAnUnsubmittedDraft() {
        Document doc = documentRepository.saveAndFlush(new Document(
                advisor, "Draft", "Original", true, "file.pdf", "draft/owned.pdf", "application/pdf", 10, "a".repeat(64)
        ));
        var metadata = new CreateDocumentUpdateRequest("Edited", null, false);
        for (Account requester : List.of(admin, otherAdvisor)) {
            assertThatThrownBy(() -> documentService.updateDraft(requester.getId(), doc.getId(), metadata))
                    .isInstanceOf(ResponseStatusException.class)
                    .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        }
        Document original = documentRepository.findById(doc.getId()).orElseThrow();
        assertThat(original.getTitle()).isEqualTo("Draft");
        assertThat(original.getDescription()).isEqualTo("Original");
        assertThat(original.isAllowDownload()).isTrue();
    }

    @Test
    void rejectedDraftCanBeEditedAndDeletedWithoutLosingReviewHistory() throws IOException {
        Document doc = documentRepository.saveAndFlush(new Document(
                advisor, "Draft", "Original", true, "file.pdf", "draft/deleted.pdf", "application/pdf", 10, "a".repeat(64)
        ));
        var metadata = new CreateDocumentUpdateRequest("Edited", "  Revised  ", false);
        UUID requestId = requestService.createAddRequest(advisor.getId(), doc.getId());
        assertThatThrownBy(() -> documentService.updateDraft(advisor.getId(), doc.getId(), metadata))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThatThrownBy(() -> documentService.deleteDraft(advisor.getId(), doc.getId()))
                .isInstanceOf(ResponseStatusException.class);

        requestService.rejectRequest(admin.getId(), requestId, "Needs revision");
        documentService.updateDraft(advisor.getId(), doc.getId(), metadata);
        Document updated = documentRepository.findById(doc.getId()).orElseThrow();
        assertThat(updated.getDescription()).isEqualTo("Revised");
        assertThat(updated.isAllowDownload()).isFalse();

        documentService.deleteDraft(advisor.getId(), doc.getId());
        assertThat(documentRepository.findById(doc.getId())).isEmpty();
        verify(documentStorageService).delete(doc.getStoragePath());
        var history = requestService.getMyRequests(advisor.getId()).getFirst();
        assertThat(history.documentId()).isEqualTo(doc.getId());
        assertThat(history.documentTitle()).isEqualTo("Edited");
        assertThat(history.rejectionReason()).isEqualTo("Needs revision");
    }

    @Test
    void rolledBackDraftDeletionKeepsStoredFile() throws IOException {
        Document doc = documentRepository.saveAndFlush(new Document(
                advisor, "Draft", null, true, "file.pdf", "draft/rollback.pdf", "application/pdf", 10, "a".repeat(64)
        ));
        transactionTemplate.executeWithoutResult(status -> {
            documentService.deleteDraft(advisor.getId(), doc.getId());
            status.setRollbackOnly();
        });

        assertThat(documentRepository.existsById(doc.getId())).isTrue();
        verify(documentStorageService, never()).delete(doc.getStoragePath());
    }

    @Test
    void storageFailureAfterCommitLeavesDraftDeleted() throws IOException {
        Document doc = documentRepository.saveAndFlush(new Document(
                advisor, "Draft", null, true, "file.pdf", "draft/unavailable.pdf", "application/pdf", 10, "a".repeat(64)
        ));
        doThrow(new IOException("Storage unavailable")).when(documentStorageService).delete(doc.getStoragePath());

        documentService.deleteDraft(advisor.getId(), doc.getId());

        assertThat(documentRepository.existsById(doc.getId())).isFalse();
        verify(documentStorageService).delete(doc.getStoragePath());
    }

    @Test
    void concurrentUploadsWithDifferentNamesAndOwnersKeepOnlyOneFile() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        S3Client client = mock(S3Client.class);
        var storage = new RustFsDocumentStorageService(
                client, new DocumentUploadValidator(), new RustFsBucket(client, "test-documents"));
        var firstFile = storage.store(pdf("first.pdf"), "application/pdf");
        var secondFile = storage.store(pdf("second.pdf"), "application/pdf");
        assertThat(firstFile.checksumSha256()).isEqualTo(secondFile.checksumSha256());
        CyclicBarrier stored = new CyclicBarrier(2);
        when(documentStorageService.store(any(), any())).thenAnswer(call -> {
            MockMultipartFile file = call.getArgument(0);
            stored.await(10, TimeUnit.SECONDS);
            return firstFile.originalFilename().equals(file.getOriginalFilename()) ? firstFile : secondFile;
        });

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> uploadStatus(mvc, advisor, "first.pdf"));
            var second = pool.submit(() -> uploadStatus(mvc, otherAdvisor, "second.pdf"));
            assertThat(List.of(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(201, 409);
        }

        assertThat(documentRepository.count()).isOne();
        Document saved = documentRepository.findAll().getFirst();
        var rejected = saved.getStoragePath().equals(firstFile.storagePath()) ? secondFile : firstFile;
        verify(documentStorageService).delete(rejected.storagePath());
        verify(documentStorageService, never()).delete(saved.getStoragePath());
    }

    private int uploadStatus(MockMvc mvc, Account owner, String filename) throws Exception {
        var result = mvc.perform(multipart("/api/documents")
                .file(pdf(filename)).param("title", "Quy chế").param("description", "Mô tả")
                .header("Authorization", "Bearer " + tokens.issue(owner).accessToken()));
        if (result.andReturn().getResponse().getStatus() == 409) {
            result.andExpect(jsonPath("$.code").value("DOCUMENT_DUPLICATE"))
                    .andExpect(jsonPath("$.message").value("A document with the same content already exists"))
                    .andExpect(jsonPath("$.documentId").doesNotExist())
                    .andExpect(jsonPath("$.storagePath").doesNotExist());
        }
        return result.andReturn().getResponse().getStatus();
    }

    @Test
    void duplicateIsBlockedEvenWhenAllMatchingDocumentsAreArchived() throws IOException {
        Document old = createActiveDocument("Original", null, true);
        Document another = createActiveDocument("Another copy", null, true);
        var file = pdf("next.pdf");
        var upload = new UploadDocumentRequest(file, "New", "Description", true);
        when(documentStorageService.store(file, "application/pdf"))
                .thenReturn(storedFile(file, "a".repeat(64)));
        assertThatThrownBy(() -> documentService.uploadDocument(otherAdvisor.getId(), upload))
                .isInstanceOf(DuplicateDocumentException.class);

        old.archive();
        documentRepository.saveAndFlush(old);
        assertThatThrownBy(() -> documentService.uploadDocument(otherAdvisor.getId(), upload))
                .isInstanceOf(DuplicateDocumentException.class);

        another.archive();
        documentRepository.saveAndFlush(another);
        assertThatThrownBy(() -> documentService.uploadDocument(otherAdvisor.getId(), upload))
                .isInstanceOf(DuplicateDocumentException.class);
        assertThat(documentRepository.findAll()).hasSize(2)
                .allMatch(doc -> doc.getLifecycleStatus() == DocumentLifecycleStatus.ARCHIVED);
        verify(documentStorageService, never()).delete(old.getStoragePath());
        verify(documentStorageService, never()).delete(another.getStoragePath());
    }

    @Test
    void sameContentCanBeUploadedAfterDraftIsPhysicallyDeleted() throws IOException {
        var file = pdf("guide.pdf");
        var upload = new UploadDocumentRequest(file, "Guide", "Description", true);
        when(documentStorageService.store(file, "application/pdf")).thenReturn(storedFile(file, "a".repeat(64)));
        var draft = documentService.uploadDocument(advisor.getId(), upload);
        documentService.deleteDraft(advisor.getId(), draft.documentId());

        var replacement = documentService.uploadDocument(otherAdvisor.getId(), upload);
        assertThat(replacement.documentId()).isNotEqualTo(draft.documentId());
        assertThat(replacement.lifecycleStatus()).isEqualTo(DocumentLifecycleStatus.DRAFT);
        assertThat(replacement.ragStatus()).isEqualTo(RagStatus.NOT_INDEXED);
        assertThat(documentRepository.count()).isOne();
    }

    @Test
    void processingAndFailedDraftsStillBlockDuplicateUploads() throws IOException {
        Document old = documentRepository.saveAndFlush(new Document(
                advisor, "Old", null, true, "old.pdf", "draft/old.pdf", "application/pdf", 10, "a".repeat(64)
        ));
        var file = pdf("new.pdf");
        var upload = new UploadDocumentRequest(file, "New", "Description", true);
        when(documentStorageService.store(file, "application/pdf")).thenReturn(storedFile(file, "a".repeat(64)));
        old.startRagProcessing();
        documentRepository.saveAndFlush(old);
        assertThatThrownBy(() -> documentService.uploadDocument(otherAdvisor.getId(), upload))
                .isInstanceOf(DuplicateDocumentException.class);
        old.failRagIndexing();
        documentRepository.saveAndFlush(old);
        assertThatThrownBy(() -> documentService.uploadDocument(advisor.getId(), upload))
                .isInstanceOf(DuplicateDocumentException.class);

        requestService.retryRag(admin.getId(), old.getId());
        verify(aiServiceClient).ingestFromStorage(any(AiServiceIngestRequest.class));
        assertThat(documentRepository.findById(old.getId()).orElseThrow().getRagStatus()).isEqualTo(RagStatus.PROCESSING);
    }

    @Test
    void sameNameWithDifferentContentIsAllowedAndRollbackDeletesOnlyNewFile() throws IOException {
        Document old = createActiveDocument("Original", null, true);
        var file = pdf(old.getOriginalFilename());
        var upload = new UploadDocumentRequest(file, "New", "Description", true);
        var stored = storedFile(file, "b".repeat(64));
        when(documentStorageService.store(file, "application/pdf")).thenReturn(stored);
        transactionTemplate.executeWithoutResult(tx -> {
            documentService.uploadDocument(advisor.getId(), upload);
            assertThat(documentRepository.count()).isEqualTo(2);
            tx.setRollbackOnly();
        });
        assertThat(documentRepository.count()).isOne();
        verify(documentStorageService).delete(stored.storagePath());
        verify(documentStorageService, never()).delete(old.getStoragePath());
    }

    @Test
    void pendingLegacyDraftCanBeReviewedRejectedAndFixedButNotApproved() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String adminToken = "Bearer " + tokens.issue(admin).accessToken();
        Document old = documentRepository.saveAndFlush(new Document(
                advisor, "Old", null, true, "old.pdf", "draft/old.pdf", "application/pdf", 10, "a".repeat(64)
        ));
        mvc.perform(post("/api/document-requests/documents/{id}", old.getId())
                        .header("Authorization", "Bearer " + tokens.issue(advisor).accessToken()))
                .andExpect(status().isBadRequest());
        assertThat(requestRepository.count()).isZero();
        UUID id = requestRepository.saveAndFlush(new DocumentRagRequest(old, advisor)).getId();
        when(documentStorageService.loadBytes(old.getStoragePath())).thenReturn(new byte[]{1});
        assertThat(requestService.getReviewFile(admin.getId(), id).content()).isNotEmpty();
        mvc.perform(post("/api/document-requests/{id}/approve", id).header("Authorization", adminToken))
                .andExpect(status().isBadRequest());
        assertThat(requestRepository.findById(id).orElseThrow().getStatus()).isEqualTo(DocumentRequestStatus.PENDING);
        verify(aiServiceClient, never()).ingestFromStorage(any());
        mvc.perform(post("/api/document-requests/{id}/reject", id).header("Authorization", adminToken)
                        .contentType("application/json").content("{\"reason\":\"Thiếu mô tả\"}"))
                .andExpect(status().isNoContent());
        assertThat(requestRepository.findById(id).orElseThrow().getStatus()).isEqualTo(DocumentRequestStatus.REJECTED);
        documentService.updateDraft(advisor.getId(), old.getId(), new CreateDocumentUpdateRequest("Old", "Bổ sung", true));
        assertThat(requestService.createAddRequest(advisor.getId(), old.getId())).isNotNull();
    }

    @Test
    void onlyAdvisorsCanUploadDocuments() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        for (Account account : List.of(admin, student)) {
            mvc.perform(multipart("/api/documents").file(pdf("rules.pdf"))
                            .param("title", "Rules").param("description", "Valid")
                            .header("Authorization", "Bearer " + tokens.issue(account).accessToken()))
                    .andExpect(status().isForbidden());
        }
        verify(documentStorageService, never()).store(any(), any());
    }

    @Test
    void uploadAndEditRequireTrimmedDescriptionUpTo2000Characters() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String token = "Bearer " + tokens.issue(advisor).accessToken();
        var file = pdf("rules.pdf");
        String description = "Đ".repeat(1999) + "📚";
        for (String value : new String[]{null, "", "   ", "\u00a0\u2007", "\u0085", description + "x"}) {
            var request = multipart("/api/documents").file(file).param("title", "Rules");
            if (value != null) {
                request.param("description", value);
            }
            mvc.perform(request.header("Authorization", token)).andExpect(status().isBadRequest());
        }
        verify(documentStorageService, never()).store(any(), any());
        when(documentStorageService.store(any(), any())).thenReturn(storedFile(file, "a".repeat(64)));
        mvc.perform(multipart("/api/documents").file(file).param("title", "Rules")
                        .param("description", " \u00a0" + description + "\n ").header("Authorization", token))
                .andExpect(status().isCreated());
        Document draft = documentRepository.findAll().getFirst();
        assertThat(draft.getDescription()).isEqualTo(description);

        String url = "/api/documents/" + draft.getId() + "/draft";
        String fields = "{\"title\":\"Updated\",\"allowDownload\":true";
        for (String value : List.of("", ",\"description\":null", ",\"description\":\"\"",
                ",\"description\":\"    \"", ",\"description\":\"" + description + "x\"")) {
            mvc.perform(put(url).header("Authorization", token).contentType("application/json")
                    .content(fields + value + "}")).andExpect(status().isBadRequest());
        }
        assertThat(documentRepository.findById(draft.getId()).orElseThrow().getTitle()).isEqualTo("Rules");
        String updated = "B".repeat(2000);
        mvc.perform(put(url).header("Authorization", token).contentType("application/json")
                .content(fields + ",\"description\":\"  " + updated + "  \"}")).andExpect(status().isNoContent());
        assertThat(documentRepository.findById(draft.getId()).orElseThrow().getDescription()).isEqualTo(updated);
    }

    @Test
    void uploadRejectsCorruptAndBlankFilesWithoutStoringAndAcceptsTableOnlyDocx() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        String token = "Bearer " + tokens.issue(advisor).accessToken();

        MockMultipartFile cutPdf = new MockMultipartFile(
                "file", "cut.pdf", "application/pdf", "%PDF-1.4\ntruncated".getBytes(StandardCharsets.UTF_8));
        MockMultipartFile blankPdf = new MockMultipartFile(
                "file", "blank.pdf", "application/pdf", BLANK_PDF_BYTES);
        MockMultipartFile badXmlDocx = new MockMultipartFile(
                "file", "badxml.docx", DOCX_MIME, createDocxBytes("<broken>"));
        MockMultipartFile blankDocx = new MockMultipartFile(
                "file", "blank.docx", DOCX_MIME,
                createDocxBytes("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                        + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                        + "<w:body><w:p><w:r><w:t>   </w:t></w:r></w:p></w:body></w:document>"));
        MockMultipartFile wrongRootDocx = new MockMultipartFile(
                "file", "wrong-root.docx", DOCX_MIME,
                createDocxBytes("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                        + "<root xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                        + "<w:t>wrong root</w:t></root>"));
        MockMultipartFile badNsDocx = new MockMultipartFile(
                "file", "bad-ns.docx", DOCX_MIME,
                createDocxBytes("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                        + "<w:document xmlns:w=\"http://example.com/fake\">"
                        + "<w:body><w:p><w:r><w:t>fake</w:t></w:r></w:p></w:body></w:document>"));

        for (MockMultipartFile invalid : List.of(cutPdf, blankPdf, badXmlDocx, blankDocx, wrongRootDocx, badNsDocx)) {
            mvc.perform(multipart("/api/documents").file(invalid)
                            .param("title", "Invalid file")
                            .param("description", "Valid description")
                            .header("Authorization", token))
                    .andExpect(status().isBadRequest());
        }

        verify(documentStorageService, never()).store(any(), any());
        assertThat(documentRepository.count()).isZero();

        MockMultipartFile tableOnlyDocx = new MockMultipartFile(
                "file", "table-only.docx", DOCX_MIME,
                createDocxBytes("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                        + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                        + "<w:body><w:tbl><w:tr><w:tc><w:p><w:r><w:t>Quy định trong bảng</w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:body></w:document>"));
        when(documentStorageService.store(any(), any())).thenReturn(new StoredDocumentFile(
                "documents/table-only.docx", "table-only.docx", DOCX_MIME, tableOnlyDocx.getSize(), "d".repeat(64)));

        mvc.perform(multipart("/api/documents").file(tableOnlyDocx)
                        .param("title", "Table only DOCX")
                        .param("description", "Valid description")
                        .header("Authorization", token))
                .andExpect(status().isCreated());
        assertThat(documentRepository.count()).isEqualTo(1);
    }

    private MockMultipartFile pdf(String name) {
        return new MockMultipartFile("file", name, "application/pdf", SAMPLE_PDF_BYTES);
    }

    private static byte[] createSamplePdfBytes(String text) {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            doc.addPage(page);
            if (text != null) {
                try (PDPageContentStream stream = new PDPageContentStream(doc, page)) {
                    stream.beginText();
                    stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    stream.newLineAtOffset(72, 720);
                    stream.showText(text);
                    stream.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not build sample PDF for tests", exception);
        }
    }

    private static byte[] createDocxBytes(String documentXml) throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
            zip.write("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>"
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();

            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write(documentXml.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.finish();
            return out.toByteArray();
        }
    }

    private StoredDocumentFile storedFile(MockMultipartFile file, String checksum) {
        return new StoredDocumentFile("documents/" + file.getOriginalFilename(), file.getOriginalFilename(),
                "application/pdf", file.getSize(), checksum);
    }

    @Test
    void concurrentDeletesAllowOnlyOnePendingRequest() throws Exception {
        Document doc = createActiveDocument("Quy chế gốc", "Mô tả", true);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Throwable> errors = new ArrayList<>();
        List<UUID> created = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> f1 = pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    UUID id = requestService.createDeleteRequest(advisor.getId(), doc.getId());
                    synchronized (created) {
                        created.add(id);
                    }
                } catch (Throwable ex) {
                    synchronized (errors) {
                        errors.add(ex);
                    }
                }
            });

            Future<?> f2 = pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    UUID id = requestService.createDeleteRequest(advisor.getId(), doc.getId());
                    synchronized (created) {
                        created.add(id);
                    }
                } catch (Throwable ex) {
                    synchronized (errors) {
                        errors.add(ex);
                    }
                }
            });

            ready.await();
            start.countDown();
            f1.get();
            f2.get();
        }

        assertThat(created).hasSize(1);
        assertThat(notifications.countUnread(admin.getId())).isEqualTo(1);
        assertThat(errors).hasSize(1);
        assertThat(errors.getFirst())
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        assertThat(requestService.getPendingRequests()).hasSize(1);
    }

    @Test
    void concurrentAdminReviewsApplyOnlyFirstDecision() throws Exception {
        Account admin2 = accountRepository.save(new Account(
                "Admin Second",
                "admin2@hcmute.edu.vn",
                "hash",
                AccountRole.ADMIN,
                AccountAccessStatus.ACTIVE,
                false
        ));
        Document doc = createActiveDocument("Quy chế cạnh tranh", "Mô tả", true);
        UUID reqId = requestService.createDeleteRequest(advisor.getId(), doc.getId());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        List<String> winners = new ArrayList<>();
        List<Throwable> errors = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<?> f1 = pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    requestService.approveRequest(admin.getId(), reqId);
                    synchronized (winners) {
                        winners.add("APPROVED");
                    }
                } catch (Throwable ex) {
                    synchronized (errors) {
                        errors.add(ex);
                    }
                }
            });

            Future<?> f2 = pool.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    requestService.rejectRequest(admin2.getId(), reqId, "Từ chối");
                    synchronized (winners) {
                        winners.add("REJECTED");
                    }
                } catch (Throwable ex) {
                    synchronized (errors) {
                        errors.add(ex);
                    }
                }
            });

            ready.await();
            start.countDown();
            f1.get();
            f2.get();
        }

        assertThat(winners).hasSize(1);
        assertThat(errors).hasSize(1);
        assertThat(requestService.getPendingRequests()).isEmpty();
        assertThat(notifications.countUnread(advisor.getId())).isEqualTo(1);
        assertThat(notifications.countUnread(otherAdvisor.getId())).isZero();

        GlobalExceptionHandler exceptionHandler = new GlobalExceptionHandler();
        Throwable loser = errors.getFirst();
        if (loser instanceof ResponseStatusException rse) {
            assertThat(exceptionHandler.handleResponseStatus(rse).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        } else if (loser instanceof IllegalStateException ise) {
            assertThat(exceptionHandler.handleIllegalState(ise).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        } else {
            throw new AssertionError("Unexpected loser exception type", loser);
        }

        Document persistedDoc = documentRepository.findById(doc.getId()).orElseThrow();
        DocumentRagRequestResponse reviewed = requestService.getMyRequests(advisor.getId()).getFirst();
        if ("APPROVED".equals(winners.getFirst())) {
            assertThat(reviewed.status()).isEqualTo(DocumentRequestStatus.APPROVED);
            assertThat(reviewed.reviewedByName()).isEqualTo("Admin Reviewer");
            assertThat(reviewed.rejectionReason()).isNull();
            assertThat(persistedDoc.getLifecycleStatus()).isEqualTo(DocumentLifecycleStatus.ARCHIVED);
        } else {
            assertThat(winners.getFirst()).isEqualTo("REJECTED");
            assertThat(reviewed.status()).isEqualTo(DocumentRequestStatus.REJECTED);
            assertThat(reviewed.reviewedByName()).isEqualTo("Admin Second");
            assertThat(reviewed.rejectionReason()).isEqualTo("Từ chối");
            assertThat(persistedDoc.getTitle()).isEqualTo("Quy chế cạnh tranh");
        }
    }

    @Test
    void deleteWorkflowArchivesDocumentBlocksFileEndpointsAndIgnoresLateCallbacks() throws Exception {
        Document doc = createActiveDocument("Quy chế thu hồi", "Mô tả", true);
        Document remainingActiveDoc = createActiveDocument("Quy chế còn hiệu lực", "Mô tả", true);
        when(documentStorageService.loadUtf8Text("extracted/" + doc.getId() + ".md")).thenReturn("# Noi dung");
        when(documentStorageService.loadBytes(doc.getStoragePath())).thenReturn("pdf-data".getBytes(StandardCharsets.UTF_8));

        UUID deleteReqId = requestService.createDeleteRequest(advisor.getId(), doc.getId());

        var submitted = notifications.getNotifications(admin.getId(), 0, 1).getContent().getFirst();
        assertThat(submitted.type()).isEqualTo(NotificationType.DOCUMENT_DELETE_REQUESTED);
        assertThat(submitted.requestId()).isEqualTo(deleteReqId);
        assertThat(documentRepository.findRagEligibleDocumentIds())
                .containsExactlyInAnyOrder(doc.getId(), remainingActiveDoc.getId());
        assertThat(documentService.getDocumentContent(student.getId(), doc.getId()).markdownContent()).isEqualTo("# Noi dung");
        assertThat(documentService.previewDocument(student.getId(), doc.getId()).content()).isNotEmpty();
        assertThat(documentService.downloadDocument(student.getId(), doc.getId()).content()).isNotEmpty();

        requestService.approveRequest(admin.getId(), deleteReqId);

        var result = notifications.getNotifications(advisor.getId(), 0, 1).getContent().getFirst();
        assertThat(result.type()).isEqualTo(NotificationType.DOCUMENT_DELETE_APPROVED);
        assertThat(result.requestId()).isEqualTo(deleteReqId);
        Document archived = documentRepository.findById(doc.getId()).orElseThrow();
        assertThat(archived.getLifecycleStatus()).isEqualTo(DocumentLifecycleStatus.ARCHIVED);
        assertThat(archived.getRagStatus()).isEqualTo(RagStatus.DISABLED);
        assertThat(archived.getArchivedAt()).isNotNull();
        verify(aiServiceClient).deleteDocumentVectors(doc.getId().toString());
        assertThat(documentRepository.findRagEligibleDocumentIds())
                .containsExactly(remainingActiveDoc.getId());

        List<DocumentRagRequestResponse> history = requestService.getMyRequests(advisor.getId());
        assertThat(history).hasSize(1);
        assertThat(history.getFirst().requestType()).isEqualTo(DocumentRequestType.DELETE);
        assertThat(history.getFirst().status()).isEqualTo(DocumentRequestStatus.APPROVED);
        assertThat(history.getFirst().reviewedByName()).isEqualTo("Admin Reviewer");
        assertThat(history.getFirst().reviewedAt()).isNotNull();

        for (UUID actorId : List.of(student.getId(), advisor.getId(), admin.getId())) {
            assertThatThrownBy(() -> documentService.getDocumentContent(actorId, doc.getId()))
                    .isInstanceOf(ResponseStatusException.class)
                    .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
            assertThatThrownBy(() -> documentService.previewDocument(actorId, doc.getId()))
                    .isInstanceOf(ResponseStatusException.class)
                    .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
            assertThatThrownBy(() -> documentService.downloadDocument(actorId, doc.getId()))
                    .isInstanceOf(ResponseStatusException.class)
                    .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        }

        ragStatusService.markReady(doc.getId());
        ragStatusService.markFailed(doc.getId());

        Document afterLateCallbacks = documentRepository.findById(doc.getId()).orElseThrow();
        assertThat(afterLateCallbacks.getLifecycleStatus()).isEqualTo(DocumentLifecycleStatus.ARCHIVED);
        assertThat(afterLateCallbacks.getRagStatus()).isEqualTo(RagStatus.DISABLED);
        assertThatThrownBy(() -> documentService.downloadDocument(student.getId(), doc.getId()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void addRegressionAndAdvisorDraftVisibilityWorkOnPostgres() {
        Document draftDoc = documentRepository.save(new Document(
                advisor,
                "Tài liệu ADD",
                "Mô tả ADD",
                true,
                "add.pdf",
                "documents/" + UUID.randomUUID() + ".pdf",
                "application/pdf",
                2048L,
                "b".repeat(64)
        ));

        assertThat(documentService.getDocuments(advisor.getId())).hasSize(1);
        assertThat(documentService.getDocuments(otherAdvisor.getId())).isEmpty();

        when(aiServiceClient.ingestFromStorage(any(AiServiceIngestRequest.class)))
                .thenReturn(new AiServiceIngestResponse("processing", draftDoc.getId().toString(), "Accepted"));

        UUID addReqId = requestService.createAddRequest(advisor.getId(), draftDoc.getId());
        requestService.approveRequest(admin.getId(), addReqId);
        var result = notifications.getNotifications(advisor.getId(), 0, 10).getContent().getFirst();
        assertThat(result.type()).isEqualTo(NotificationType.DOCUMENT_ADD_APPROVED);
        assertThat(result.requestId()).isEqualTo(addReqId);
        assertThat(result.content()).isEqualTo("Tài liệu “" + draftDoc.getTitle() + "” đã được chuyển sang bước xử lý.");
        Document processingDoc = documentRepository.findById(draftDoc.getId()).orElseThrow();
        assertThat(processingDoc.getRagAttemptId()).isNotNull();
        ragStatusService.markReady(draftDoc.getId(), processingDoc.getRagAttemptId());
        assertThat(notifications.countUnread(advisor.getId())).isEqualTo(1);
        assertThat(notifications.getNotifications(advisor.getId(), 0, 10).getContent()).containsExactly(result);

        Document readyDoc = documentRepository.findById(draftDoc.getId()).orElseThrow();
        assertThat(readyDoc.getLifecycleStatus()).isEqualTo(DocumentLifecycleStatus.ACTIVE);
        assertThat(readyDoc.getRagStatus()).isEqualTo(RagStatus.READY);
        assertThat(documentService.getDocuments(otherAdvisor.getId())).hasSize(1);
    }

    @Test
    void ownerAdvisorCannotReadOrDownloadProcessingOrFailedDraftsAndAdminReviewFileRespectsState() throws Exception {
        Document processingDoc = documentRepository.save(new Document(
                advisor,
                "Đang xử lý",
                "Mô tả",
                true,
                "processing.pdf",
                "documents/" + UUID.randomUUID() + ".pdf",
                "application/pdf",
                2048L,
                "c".repeat(64)
        ));
        processingDoc.startRagProcessing();
        processingDoc = documentRepository.saveAndFlush(processingDoc);

        Document failedDoc = documentRepository.save(new Document(
                advisor,
                "Xử lý thất bại",
                "Mô tả",
                true,
                "failed.pdf",
                "documents/" + UUID.randomUUID() + ".pdf",
                "application/pdf",
                2048L,
                "d".repeat(64)
        ));
        failedDoc.startRagProcessing();
        failedDoc.failRagIndexing();
        failedDoc = documentRepository.saveAndFlush(failedDoc);

        var advisorVisibleDocs = documentService.getDocuments(advisor.getId());
        assertThat(advisorVisibleDocs)
                .extracting(doc -> doc.documentId())
                .contains(processingDoc.getId(), failedDoc.getId());

        for (UUID blockedId : List.of(processingDoc.getId(), failedDoc.getId())) {
            assertThatThrownBy(() -> documentService.getDocumentContent(advisor.getId(), blockedId))
                    .isInstanceOf(ResponseStatusException.class)
                    .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
            assertThatThrownBy(() -> documentService.previewDocument(advisor.getId(), blockedId))
                    .isInstanceOf(ResponseStatusException.class)
                    .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
            assertThatThrownBy(() -> documentService.downloadDocument(advisor.getId(), blockedId))
                    .isInstanceOf(ResponseStatusException.class)
                    .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        }

        Account secondAdmin = accountRepository.save(new Account(
                "Second Admin",
                "admin2-review@hcmute.edu.vn",
                "hash",
                AccountRole.ADMIN,
                AccountAccessStatus.ACTIVE,
                false
        ));
        Document reviewPdfDoc = documentRepository.save(new Document(
                advisor,
                "PDF không cho SV tải",
                "Mô tả",
                false,
                "restricted-review.pdf",
                "documents/" + UUID.randomUUID() + ".pdf",
                "application/pdf",
                2048L,
                "e".repeat(64)
        ));
        UUID reviewReqId = requestService.createAddRequest(advisor.getId(), reviewPdfDoc.getId());
        when(documentStorageService.loadBytes(reviewPdfDoc.getStoragePath()))
                .thenReturn("%PDF-1.4 review".getBytes(StandardCharsets.UTF_8));

        var reviewFile = requestService.getReviewFile(admin.getId(), reviewReqId);
        assertThat(reviewFile.originalFilename()).isEqualTo("restricted-review.pdf");
        assertThat(reviewFile.mimeType()).isEqualTo("application/pdf");
        assertThat(reviewFile.allowDownload()).isFalse();
        assertThat(reviewFile.content()).isEqualTo("%PDF-1.4 review".getBytes(StandardCharsets.UTF_8));

        when(aiServiceClient.ingestFromStorage(any(AiServiceIngestRequest.class)))
                .thenReturn(new AiServiceIngestResponse("processing", reviewPdfDoc.getId().toString(), "Accepted"));
        requestService.approveRequest(admin.getId(), reviewReqId);

        assertThatThrownBy(() -> requestService.getReviewFile(secondAdmin.getId(), reviewReqId))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    private void assertIsolatedTestSchema() {
        String currentSchema;
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT current_schema()")) {
            currentSchema = rs.next() ? rs.getString(1) : null;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to verify isolated PostgreSQL test schema", ex);
        }

        String expectedSchema = PostgresTestSchemaExtension.getTestSchema();
        if (currentSchema == null
                || "public".equalsIgnoreCase(currentSchema)
                || !currentSchema.startsWith("sia_test_it_")
                || !currentSchema.equals(expectedSchema)) {
            throw new IllegalStateException(
                    "Refusing to run destructive test setup outside isolated schema; expected="
                            + expectedSchema + ", actual=" + currentSchema
            );
        }
    }

    @Test
    void concurrentFolderAddsPreserveBothDocumentsAndRemovalLeavesOriginalIntact() throws Exception {
        Document first = createActiveDocument("First folder document", null, true);
        Document second = createActiveDocument("Second folder document", null, true);
        UUID folderId = UUID.randomUUID();
        folderService.changeFolder(advisor.getId(), new DocumentFolderChangeRequest(
                DocumentFolderChangeRequest.Action.CREATE, folderId, "Test folder", null));
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<DocumentFolderChangeResponse>> additions = new ArrayList<>();
            for (Document document : List.of(first, second)) {
                additions.add(executor.submit(() -> {
                    start.await();
                    return folderService.changeFolder(advisor.getId(), new DocumentFolderChangeRequest(
                            DocumentFolderChangeRequest.Action.ADD, folderId, null, List.of(document.getId())));
                }));
            }
            start.countDown();
            for (Future<DocumentFolderChangeResponse> addition : additions) {
                assertThat(addition.get(10, TimeUnit.SECONDS).changedDocumentIds()).hasSize(1);
            }
        }

        assertThat(folderService.getFolders(otherAdvisor.getId())).hasSize(1);
        assertThat(folderService.getFolders(otherAdvisor.getId()).getFirst().documentIds())
                .containsExactlyInAnyOrder(first.getId(), second.getId());
        assertThat(folderService.getFolders(admin.getId())).hasSize(1);
        assertThat(folderService.getFolders(admin.getId()).getFirst().documentIds())
                .containsExactlyInAnyOrder(first.getId(), second.getId());
        assertThat(folderService.getFolders(advisor.getId()).getFirst().documentIds())
                .containsExactlyInAnyOrder(first.getId(), second.getId());

        // Admin renames the folder created by advisor and advisor sees the update.
        folderService.changeFolder(admin.getId(), new DocumentFolderChangeRequest(
                DocumentFolderChangeRequest.Action.RENAME, folderId, "Renamed shared folder", null));
        assertThat(folderService.getFolders(advisor.getId()).getFirst().name())
                .isEqualTo("Renamed shared folder");

        // An unsubmitted draft added by advisor stays hidden from otherAdvisor and is preserved when otherAdvisor edits.
        Document privateDraft = documentRepository.save(new Document(
                advisor,
                "Private draft",
                null,
                true,
                "draft.pdf",
                "documents/" + UUID.randomUUID() + ".pdf",
                "application/pdf",
                1024L,
                "b".repeat(64)
        ));
        folderService.changeFolder(advisor.getId(), new DocumentFolderChangeRequest(
                DocumentFolderChangeRequest.Action.ADD, folderId, null, List.of(privateDraft.getId())));

        assertThat(folderService.getFolders(advisor.getId()).getFirst().documentIds())
                .containsExactlyInAnyOrder(first.getId(), second.getId(), privateDraft.getId());
        assertThat(folderService.getFolders(admin.getId()).getFirst().documentIds())
                .containsExactlyInAnyOrder(first.getId(), second.getId(), privateDraft.getId());
        assertThat(folderService.getFolders(otherAdvisor.getId()).getFirst().documentIds())
                .containsExactlyInAnyOrder(first.getId(), second.getId());

        assertThat(folderService.changeFolder(advisor.getId(), new DocumentFolderChangeRequest(
                DocumentFolderChangeRequest.Action.ADD, folderId, null, List.of(first.getId())))
                .changedDocumentIds()).isEmpty();
        folderService.changeFolder(otherAdvisor.getId(), new DocumentFolderChangeRequest(
                DocumentFolderChangeRequest.Action.REMOVE, folderId, null, List.of(first.getId())));
        assertThat(folderService.getFolders(otherAdvisor.getId()).getFirst().documentIds())
                .containsExactly(second.getId());
        assertThat(folderService.getFolders(advisor.getId()).getFirst().documentIds())
                .containsExactlyInAnyOrder(second.getId(), privateDraft.getId());
        assertThat(documentRepository.findById(first.getId())).isPresent();

        // Deleting a draft physically cascades in PostgreSQL to clean up document_folder_items (0 orphan rows).
        documentService.deleteDraft(advisor.getId(), privateDraft.getId());
        Integer orphanItemCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM document_folder_items WHERE document_id = ?",
                Integer.class,
                privateDraft.getId()
        );
        assertThat(orphanItemCount).isZero();
        assertThat(folderService.getFolders(advisor.getId()).getFirst().documentIds())
                .containsExactly(second.getId());

        // Partial unique index & branch ON DELETE CASCADE across 5 nested levels.
        UUID childId = UUID.randomUUID();
        UUID grandChildId = UUID.randomUUID();
        folderService.changeFolder(advisor.getId(), new DocumentFolderChangeRequest(
                DocumentFolderChangeRequest.Action.CREATE, childId, folderId, "Học vụ", null));
        folderService.changeFolder(advisor.getId(), new DocumentFolderChangeRequest(
                DocumentFolderChangeRequest.Action.CREATE, grandChildId, childId, "Biểu mẫu", null));
        folderService.changeFolder(advisor.getId(), new DocumentFolderChangeRequest(
                DocumentFolderChangeRequest.Action.ADD, grandChildId, null, null, List.of(second.getId())));

        assertThatThrownBy(() -> folderService.changeFolder(admin.getId(), new DocumentFolderChangeRequest(
                DocumentFolderChangeRequest.Action.CREATE, UUID.randomUUID(), folderId, "học vụ", null)))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        folderService.changeFolder(admin.getId(), new DocumentFolderChangeRequest(
                DocumentFolderChangeRequest.Action.DELETE, childId, null, null, null));
        assertThat(folderService.getFolders(advisor.getId())).hasSize(1);
        assertThat(documentRepository.findById(second.getId())).isPresent();
    }

    private Document createActiveDocument(String title, String description, boolean allowDownload) {
        Document doc = new Document(
                advisor,
                title,
                description,
                allowDownload,
                "doc.pdf",
                "documents/" + UUID.randomUUID() + ".pdf",
                "application/pdf",
                2048L,
                "a".repeat(64)
        );
        doc.completeRagIndexing();
        return documentRepository.save(doc);
    }
}

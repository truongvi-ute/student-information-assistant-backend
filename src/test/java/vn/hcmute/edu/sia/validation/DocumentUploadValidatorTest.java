package vn.hcmute.edu.sia.validation;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DocumentUploadValidatorTest {

    private static final String PDF_MIME = "application/pdf";
    private static final String DOCX_MIME =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String WML_NS =
            "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final int MAX_FILE_SIZE_BYTES = 20_971_520;

    private final DocumentUploadValidator validator = new DocumentUploadValidator();

    @Test
    void acceptsValidPdfWithText() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "file", "quy_che.pdf", PDF_MIME, buildPdfBytes(1, "Quy che dao tao HCMUTE")
        );

        assertThat(validator.validateAndGetMimeType(file)).isEqualTo(PDF_MIME);
    }

    @Test
    void acceptsValidDocxWithParagraphText() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<w:document xmlns:w=\"" + WML_NS + "\">"
                + "<w:body><w:p><w:r><w:t>Quy định học vụ</w:t></w:r></w:p></w:body>"
                + "</w:document>";
        MockMultipartFile file = new MockMultipartFile(
                "file", "quy_dinh.docx", DOCX_MIME, buildDocxBytes(xml, true, true)
        );

        assertThat(validator.validateAndGetMimeType(file)).isEqualTo(DOCX_MIME);
    }

    @Test
    void acceptsValidDocxWithTableOnlyContent() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<w:document xmlns:w=\"" + WML_NS + "\">"
                + "<w:body><w:tbl><w:tr><w:tc><w:p><w:r><w:t>15 tín chỉ</w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:body>"
                + "</w:document>";
        MockMultipartFile file = new MockMultipartFile(
                "file", "table_only.docx", DOCX_MIME, buildDocxBytes(xml, true, true)
        );

        assertThat(validator.validateAndGetMimeType(file)).isEqualTo(DOCX_MIME);
    }

    @Test
    void rejectsTruncatedCorruptPdf() {
        byte[] cut = "%PDF-1.4\n1 0 obj\n<< /Type /Catalog".getBytes(StandardCharsets.US_ASCII);
        byte[] padded100 = Arrays.copyOf(cut, 100);
        MockMultipartFile file = new MockMultipartFile("file", "cut.pdf", PDF_MIME, padded100);

        assertThatThrownBy(() -> validator.validateAndGetMimeType(file))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only valid PDF and DOCX files are allowed");
    }

    @Test
    void rejectsBlankPdfWithMultipleEmptyPages() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "file", "blankpdf.pdf", PDF_MIME, buildPdfBytes(2, null)
        );

        assertThatThrownBy(() -> validator.validateAndGetMimeType(file))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Uploaded PDF file must contain extractable text");
    }

    @Test
    void rejectsDocxWithMalformedWordDocumentXml() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "file", "badxml.docx", DOCX_MIME, buildDocxBytes("<broken>", true, true)
        );

        assertThatThrownBy(() -> validator.validateAndGetMimeType(file))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only valid PDF and DOCX files are allowed");
    }

    @Test
    void rejectsDocxMissingWordDocumentXml() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "file", "missingxml.docx", DOCX_MIME, buildDocxBytes(null, true, false)
        );

        assertThatThrownBy(() -> validator.validateAndGetMimeType(file))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only valid PDF and DOCX files are allowed");
    }

    @Test
    void rejectsBlankDocxWithEmptyAndWhitespaceOnlyText() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<w:document xmlns:w=\"" + WML_NS + "\">"
                + "<w:body><w:p/><w:p><w:r><w:t> \u00A0\n\t </w:t></w:r></w:p></w:body>"
                + "</w:document>";
        MockMultipartFile file = new MockMultipartFile(
                "file", "blankdocx.docx", DOCX_MIME, buildDocxBytes(xml, true, true)
        );

        assertThatThrownBy(() -> validator.validateAndGetMimeType(file))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Uploaded DOCX file must contain extractable text or table content");
    }

    @Test
    void rejectsDocxWithWrongRootElement() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<root xmlns:w=\"" + WML_NS + "\"><w:t>Not a Word document</w:t></root>";
        MockMultipartFile file = new MockMultipartFile(
                "file", "wrong_root.docx", DOCX_MIME, buildDocxBytes(xml, true, true)
        );

        assertThatThrownBy(() -> validator.validateAndGetMimeType(file))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only valid PDF and DOCX files are allowed");
    }

    @Test
    void rejectsDocxMissingBodyElement() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<w:document xmlns:w=\"" + WML_NS + "\"><w:t>No body element</w:t></w:document>";
        MockMultipartFile file = new MockMultipartFile(
                "file", "missing_body.docx", DOCX_MIME, buildDocxBytes(xml, true, true)
        );

        assertThatThrownBy(() -> validator.validateAndGetMimeType(file))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only valid PDF and DOCX files are allowed");
    }

    @Test
    void rejectsDocxWithTextOutsideBody() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<w:document xmlns:w=\"" + WML_NS + "\">"
                + "<w:background><w:t>Outside body</w:t></w:background>"
                + "<w:body><w:p/></w:body>"
                + "</w:document>";
        MockMultipartFile file = new MockMultipartFile(
                "file", "outside_body.docx", DOCX_MIME, buildDocxBytes(xml, true, true)
        );

        assertThatThrownBy(() -> validator.validateAndGetMimeType(file))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Uploaded DOCX file must contain extractable text or table content");
    }

    @Test
    void rejectsDocxWithInvalidNamespace() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<w:document xmlns:w=\"http://example.com/fake\">"
                + "<w:body><w:p><w:r><w:t>Fake namespace</w:t></w:r></w:p></w:body>"
                + "</w:document>";
        MockMultipartFile file = new MockMultipartFile(
                "file", "bad_ns.docx", DOCX_MIME, buildDocxBytes(xml, true, true)
        );

        assertThatThrownBy(() -> validator.validateAndGetMimeType(file))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only valid PDF and DOCX files are allowed");
    }

    @Test
    void rejectsDocxWithEmptyTableOnly() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<w:document xmlns:w=\"" + WML_NS + "\">"
                + "<w:body><w:tbl><w:tr><w:tc><w:p><w:r><w:t>   </w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:body>"
                + "</w:document>";
        MockMultipartFile file = new MockMultipartFile(
                "file", "empty_table.docx", DOCX_MIME, buildDocxBytes(xml, true, true)
        );

        assertThatThrownBy(() -> validator.validateAndGetMimeType(file))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Uploaded DOCX file must contain extractable text or table content");
    }

    @Test
    void acceptsValidDocxWithCustomXmlPrefix() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<word:document xmlns:word=\"" + WML_NS + "\">"
                + "<word:body><word:p><word:r><word:t>Quy định đào tạo HCMUTE</word:t></word:r></word:p></word:body>"
                + "</word:document>";
        MockMultipartFile file = new MockMultipartFile(
                "file", "custom_prefix.docx", DOCX_MIME, buildDocxBytes(xml, true, true)
        );

        assertThat(validator.validateAndGetMimeType(file)).isEqualTo(DOCX_MIME);
    }

    @Test
    void acceptsValidStrictOoxmlDocx() throws IOException {
        String strictNs = "http://purl.oclc.org/ooxml/wordprocessingml/main";
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<p:document xmlns:p=\"" + strictNs + "\">"
                + "<p:body><p:p><p:r><p:t>Strict OOXML hợp lệ</p:t></p:r></p:p></p:body>"
                + "</p:document>";
        MockMultipartFile file = new MockMultipartFile(
                "file", "strict_ooxml.docx", DOCX_MIME, buildDocxBytes(xml, true, true)
        );

        assertThat(validator.validateAndGetMimeType(file)).isEqualTo(DOCX_MIME);
    }

    @Test
    void rejectsDocxWithDoctypeEntityDeclaration() throws IOException {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<!DOCTYPE foo [<!ENTITY xxe \"boom\">]>"
                + "<w:document xmlns:w=\"" + WML_NS + "\">"
                + "<w:body><w:p><w:r><w:t>&xxe;</w:t></w:r></w:p></w:body>"
                + "</w:document>";
        MockMultipartFile file = new MockMultipartFile(
                "file", "xxe.docx", DOCX_MIME, buildDocxBytes(xml, true, true)
        );

        assertThatThrownBy(() -> validator.validateAndGetMimeType(file))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Only valid PDF and DOCX files are allowed");
    }

    @Test
    void enforcesExact20MiBLimit() throws IOException {
        byte[] basePdf = buildPdfBytes(1, "Boundary check");
        byte[] exact20MiB = padPdfWithComment(basePdf, MAX_FILE_SIZE_BYTES);
        MockMultipartFile exactFile = new MockMultipartFile("file", "exact20.pdf", PDF_MIME, exact20MiB);

        assertThat(validator.validateAndGetMimeType(exactFile)).isEqualTo(PDF_MIME);

        byte[] over20MiB = Arrays.copyOf(exact20MiB, MAX_FILE_SIZE_BYTES + 1);
        over20MiB[MAX_FILE_SIZE_BYTES] = '%';
        MockMultipartFile overFile = new MockMultipartFile("file", "over20.pdf", PDF_MIME, over20MiB);

        assertThatThrownBy(() -> validator.validateAndGetMimeType(overFile))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Document size must not exceed 20 MiB");
    }

    private static byte[] buildPdfBytes(int pages, String text) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                PDPage page = new PDPage();
                doc.addPage(page);
                if (text != null && i == 0) {
                    try (PDPageContentStream stream = new PDPageContentStream(doc, page)) {
                        stream.beginText();
                        stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                        stream.newLineAtOffset(72, 720);
                        stream.showText(text);
                        stream.endText();
                    }
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] padPdfWithComment(byte[] basePdf, int targetSize) {
        byte[] padded = Arrays.copyOf(basePdf, targetSize);
        if (basePdf.length < targetSize) {
            padded[basePdf.length] = '\n';
            if (basePdf.length + 1 < targetSize) {
                padded[basePdf.length + 1] = '%';
                Arrays.fill(padded, basePdf.length + 2, targetSize, (byte) 'a');
            }
        }
        return padded;
    }

    private static byte[] buildDocxBytes(String documentXml, boolean includeContentTypes, boolean includeWordDoc)
            throws IOException {
        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             ZipOutputStream zip = new ZipOutputStream(out)) {
            if (includeContentTypes) {
                zip.putNextEntry(new ZipEntry("[Content_Types].xml"));
                zip.write("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>"
                        .getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            if (includeWordDoc && documentXml != null) {
                zip.putNextEntry(new ZipEntry("word/document.xml"));
                zip.write(documentXml.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
            zip.finish();
            return out.toByteArray();
        }
    }
}

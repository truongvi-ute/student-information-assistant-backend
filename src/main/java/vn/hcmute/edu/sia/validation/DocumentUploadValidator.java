package vn.hcmute.edu.sia.validation;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

@Component
public class DocumentUploadValidator {

    private static final long MAX_FILE_SIZE_BYTES = 20_971_520L;
    private static final long MAX_DOCX_EXPANDED_SIZE_BYTES = 134_217_728L;
    private static final Set<String> WORDPROCESSINGML_NAMESPACES = Set.of(
            "http://schemas.openxmlformats.org/wordprocessingml/2006/main",
            "http://purl.oclc.org/ooxml/wordprocessingml/main"
    );
    private static final String PDF_MIME_TYPE = "application/pdf";
    private static final String DOCX_MIME_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    public static String requireDescription(String description) {
        if (description == null) {
            throw new IllegalArgumentException("Description must not be blank");
        }
        int start = 0;
        int end = description.length();
        while (start < end && isSpace(description.charAt(start))) {
            start++;
        }
        while (end > start && isSpace(description.charAt(end - 1))) {
            end--;
        }
        if (start == end) {
            throw new IllegalArgumentException("Description must not be blank");
        }
        if (description.codePointCount(start, end) > 2000) {
            throw new IllegalArgumentException("Description must not exceed 2000 characters");
        }
        return description.substring(start, end);
    }

    private static boolean isSpace(char character) {
        return character <= ' ' || Character.isWhitespace(character) || Character.isSpaceChar(character)
                || character == '\u0085' || character == '\uFEFF';
    }

    private static boolean hasNonWhitespaceText(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (!isSpace(text.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    public String validateAndGetMimeType(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("A non-empty document file is required");
        }
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new IllegalArgumentException("Document size must not exceed 20 MiB");
        }

        String filename = getSafeFilename(file.getOriginalFilename());
        if (filename.length() > 255) {
            throw new IllegalArgumentException("Filename must not exceed 255 characters");
        }

        String normalizedFilename = filename.toLowerCase(Locale.ROOT);
        try {
            if (normalizedFilename.endsWith(".pdf")) {
                validatePdf(file);
                return PDF_MIME_TYPE;
            }
            if (normalizedFilename.endsWith(".docx")) {
                validateDocx(file);
                return DOCX_MIME_TYPE;
            }
        } catch (IOException exception) {
            throw new IllegalArgumentException("Unable to read the uploaded document", exception);
        }

        throw new IllegalArgumentException("Only valid PDF and DOCX files are allowed");
    }

    public String getSafeFilename(String originalFilename) {
        if (originalFilename == null || originalFilename.isBlank()) {
            throw new IllegalArgumentException("Uploaded filename must not be blank");
        }

        String normalized = originalFilename.replace('\\', '/');
        String filename = normalized.substring(normalized.lastIndexOf('/') + 1)
                .replaceAll("[\\p{Cntrl}]", "_")
                .trim();
        if (filename.isBlank() || filename.equals(".") || filename.equals("..")) {
            throw new IllegalArgumentException("Uploaded filename is invalid");
        }
        return filename;
    }

    private void validatePdf(MultipartFile file) throws IOException {
        byte[] bytes = file.getBytes();
        if (!hasPdfSignature(bytes)) {
            throw new IllegalArgumentException("Only valid PDF and DOCX files are allowed");
        }

        try (PDDocument document = Loader.loadPDF(bytes)) {
            if (document.getNumberOfPages() <= 0) {
                throw new IllegalArgumentException("Only valid PDF and DOCX files are allowed");
            }
            String extractedText = new PDFTextStripper().getText(document);
            if (!hasNonWhitespaceText(extractedText)) {
                throw new IllegalArgumentException("Uploaded PDF file must contain extractable text");
            }
        } catch (IOException exception) {
            // InvalidPasswordException cũng kế thừa IOException; tệp hỏng, bị cắt cụt hoặc khóa mật khẩu đều bị từ chối.
            throw new IllegalArgumentException("Only valid PDF and DOCX files are allowed", exception);
        }
    }

    private boolean hasPdfSignature(byte[] bytes) {
        int headerLength = Math.min(bytes.length, 1024);
        byte[] signature = "%PDF-".getBytes(StandardCharsets.US_ASCII);
        for (int start = 0; start <= headerLength - signature.length; start++) {
            boolean matches = true;
            for (int offset = 0; offset < signature.length; offset++) {
                if (bytes[start + offset] != signature[offset]) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                return true;
            }
        }
        return false;
    }

    private void validateDocx(MultipartFile file) throws IOException {
        boolean hasContentTypes = false;
        boolean hasWordDocument = false;
        long expandedBytes = 0;
        byte[] buffer = new byte[8192];
        ByteArrayOutputStream wordDocumentXml = new ByteArrayOutputStream();

        try (ZipInputStream zipInputStream = new ZipInputStream(file.getInputStream())) {
            ZipEntry entry;
            while ((entry = zipInputStream.getNextEntry()) != null) {
                String entryName = entry.getName();
                boolean isWordDocument = "word/document.xml".equals(entryName);
                if ("[Content_Types].xml".equals(entryName)) {
                    hasContentTypes = true;
                } else if (isWordDocument) {
                    hasWordDocument = true;
                }

                int bytesRead;
                while ((bytesRead = zipInputStream.read(buffer)) != -1) {
                    expandedBytes += bytesRead;
                    if (expandedBytes > MAX_DOCX_EXPANDED_SIZE_BYTES) {
                        throw new IllegalArgumentException("Only valid PDF and DOCX files are allowed");
                    }
                    if (isWordDocument) {
                        wordDocumentXml.write(buffer, 0, bytesRead);
                    }
                }
                zipInputStream.closeEntry();
            }
        } catch (ZipException | EOFException exception) {
            throw new IllegalArgumentException("Only valid PDF and DOCX files are allowed", exception);
        }

        if (!hasContentTypes || !hasWordDocument) {
            throw new IllegalArgumentException("Only valid PDF and DOCX files are allowed");
        }

        validateDocxXmlContent(wordDocumentXml.toByteArray());
    }

    private void validateDocxXmlContent(byte[] wordDocumentXmlBytes) {
        if (wordDocumentXmlBytes.length == 0) {
            throw new IllegalArgumentException("Only valid PDF and DOCX files are allowed");
        }

        org.w3c.dom.Document xmlDoc;
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);
            xmlDoc = factory.newDocumentBuilder().parse(new ByteArrayInputStream(wordDocumentXmlBytes));
        } catch (SAXException | ParserConfigurationException | IOException exception) {
            throw new IllegalArgumentException("Only valid PDF and DOCX files are allowed", exception);
        }

        Element root = xmlDoc.getDocumentElement();
        String namespace = root != null ? root.getNamespaceURI() : null;
        if (root == null
                || namespace == null
                || !WORDPROCESSINGML_NAMESPACES.contains(namespace)
                || !"document".equals(root.getLocalName())) {
            throw new IllegalArgumentException("Only valid PDF and DOCX files are allowed");
        }

        Element body = findDirectChildElement(root, namespace, "body");
        if (body == null) {
            throw new IllegalArgumentException("Only valid PDF and DOCX files are allowed");
        }

        NodeList textNodes = body.getElementsByTagNameNS(namespace, "t");
        // Trong WordprocessingML, cả văn bản đoạn thường lẫn nội dung ô bảng đều nằm trong thẻ t thuộc body.
        for (int i = 0; i < textNodes.getLength(); i++) {
            if (hasNonWhitespaceText(textNodes.item(i).getTextContent())) {
                return;
            }
        }

        throw new IllegalArgumentException("Uploaded DOCX file must contain extractable text or table content");
    }

    private Element findDirectChildElement(Element parent, String namespace, String localName) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element element
                    && namespace.equals(element.getNamespaceURI())
                    && localName.equals(element.getLocalName())) {
                return element;
            }
        }
        return null;
    }
}

package vn.hcmute.edu.sia.exception;

public class DuplicateDocumentException extends RuntimeException {
    public DuplicateDocumentException() {
        super("A document with the same content already exists");
    }
}

package vn.hcmute.edu.sia.exception;

import lombok.Getter;

@Getter
public class RecallWindowExpiredException extends RuntimeException {

    public static final String CODE = "RECALL_WINDOW_EXPIRED";

    private final String code = CODE;

    public RecallWindowExpiredException() {
        this("Recall window of 120 seconds has expired");
    }

    public RecallWindowExpiredException(String message) {
        super(message);
    }
}

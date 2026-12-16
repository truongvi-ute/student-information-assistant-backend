package vn.hcmute.edu.sia.exception;

public class InvalidResetTokenException extends IllegalArgumentException {

    public InvalidResetTokenException() {
        super("Reset token is invalid or expired.");
    }
}

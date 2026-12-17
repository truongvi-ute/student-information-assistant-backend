package vn.hcmute.edu.sia.exception;

public class RegistrationUnavailableException extends RuntimeException {

    public RegistrationUnavailableException() {
        super("Registration has expired, completed or been replaced. Please register again.");
    }
}

package vn.hcmute.edu.sia.exception;

public class PasswordUnchangedException extends IllegalArgumentException {

    public PasswordUnchangedException() {
        super("New password must be different from current password.");
    }
}

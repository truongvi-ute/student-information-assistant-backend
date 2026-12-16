package vn.hcmute.edu.sia.exception;

public class OtpResendCooldownException extends RuntimeException {

    private final long resendAvailableInSeconds;

    public OtpResendCooldownException(long resendAvailableInSeconds) {
        super("OTP cannot be resent yet.");
        this.resendAvailableInSeconds = resendAvailableInSeconds;
    }

    public long getResendAvailableInSeconds() {
        return resendAvailableInSeconds;
    }
}

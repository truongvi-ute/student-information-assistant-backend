package vn.hcmute.edu.sia.dto.internal;

import vn.hcmute.edu.sia.enums.OtpPurpose;

public record IssuedOtp(String email, OtpPurpose purpose, String code, String requestId) {
    @Override
    public String toString() {
        return "IssuedOtp[purpose=" + purpose + "]";
    }
}

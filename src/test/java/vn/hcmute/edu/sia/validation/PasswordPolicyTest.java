package vn.hcmute.edu.sia.validation;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PasswordPolicyTest {

    @Test
    void generatesDifferentInitialPasswordsThatMeetThePolicy() {
        String first = PasswordPolicy.generateInitialPassword();
        String second = PasswordPolicy.generateInitialPassword();

        PasswordPolicy.validate(first);
        PasswordPolicy.validate(second);
        assertThat(first.equals(second)).isFalse();
    }

    @Test
    void enforcesBcryptByteLimitForUtf8Passwords() {
        PasswordPolicy.validate("Đ".repeat(35) + "12");
        assertThatThrownBy(() -> PasswordPolicy.validate("Đ".repeat(36) + "1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Password must not exceed 72 UTF-8 bytes.");
    }
}

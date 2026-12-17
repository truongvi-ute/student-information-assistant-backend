package vn.hcmute.edu.sia.validation;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

public final class PasswordPolicy {

    private static final int MIN_LENGTH = 6;
    private static final int MAX_LENGTH = 72;
    private static final int BCRYPT_MAX_BYTES = 72;
    private static final int INITIAL_PASSWORD_LENGTH = 16;
    private static final String ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordPolicy() {
    }

    public static String generateInitialPassword() {
        String password;
        do {
            StringBuilder candidate = new StringBuilder(INITIAL_PASSWORD_LENGTH);
            for (int i = 0; i < INITIAL_PASSWORD_LENGTH; i++) {
                candidate.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            }
            password = candidate.toString();
        } while (!containsLetter(password) || !containsDigit(password));
        validate(password);
        return password;
    }

    public static void validate(String password) {
        if (password == null || password.isBlank()) {
            throw new IllegalArgumentException(
                    "Password must not be blank."
            );
        }

        if (password.length() < MIN_LENGTH || password.length() > MAX_LENGTH) {
            throw new IllegalArgumentException(
                    "Password must be between 6 and 72 characters."
            );
        }

        if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw new IllegalArgumentException("Password must not exceed 72 UTF-8 bytes.");
        }

        if (!containsLetter(password) || !containsDigit(password)) {
            throw new IllegalArgumentException(
                    "Password must contain at least one letter and one number."
            );
        }
    }

    private static boolean containsLetter(String password) {
        return password
                .chars()
                .anyMatch(Character::isLetter);
    }

    private static boolean containsDigit(String password) {
        return password
                .chars()
                .anyMatch(Character::isDigit);
    }
}

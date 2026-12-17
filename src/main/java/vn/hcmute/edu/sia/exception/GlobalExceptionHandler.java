package vn.hcmute.edu.sia.exception;

import java.time.OffsetDateTime;

import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import vn.hcmute.edu.sia.dto.response.LoginLockResponse;
import vn.hcmute.edu.sia.dto.response.ApiErrorResponse;
import vn.hcmute.edu.sia.dto.response.OtpVerificationLockResponse;

@RestControllerAdvice
public class GlobalExceptionHandler {

        @ExceptionHandler(ResponseStatusException.class)
        public ResponseEntity<ApiErrorResponse> handleResponseStatus(ResponseStatusException exception) {
                int status = exception.getStatusCode().value();
                ApiErrorResponse response = new ApiErrorResponse(
                        status,
                        HttpStatus.valueOf(status).getReasonPhrase(),
                        exception.getReason(),
                        OffsetDateTime.now()
                );
                return ResponseEntity.status(exception.getStatusCode()).body(response);
        }

        @ExceptionHandler(IllegalArgumentException.class)
        public ResponseEntity<ApiErrorResponse> handleIllegalArgument(IllegalArgumentException exception) {
                return buildErrorResponse(
                        HttpStatus.BAD_REQUEST,
                        exception.getMessage()
                );
        }

        @ExceptionHandler(IllegalStateException.class)
        public ResponseEntity<ApiErrorResponse> handleIllegalState(IllegalStateException exception) {
                return buildErrorResponse(
                        HttpStatus.CONFLICT,
                        exception.getMessage()
                );
        }

        @ExceptionHandler(MaxUploadSizeExceededException.class)
        public ResponseEntity<ApiErrorResponse> handleMaxUploadSizeExceeded(
                MaxUploadSizeExceededException exception, HttpServletRequest request
        ) {
                if ("/api/users/me/avatar".equals(request.getServletPath())
                        || "/api/users/me".equals(request.getServletPath())) {
                        return buildErrorResponse(HttpStatus.PAYLOAD_TOO_LARGE, "Avatar size must not exceed 2 MiB.");
                }
                return buildErrorResponse(
                        HttpStatus.PAYLOAD_TOO_LARGE,
                        "Document size must not exceed 50 MiB."
                );
        }

        @ExceptionHandler(DuplicateDocumentException.class)
        public ResponseEntity<CodedErrorResponse> handleDuplicateDocument(DuplicateDocumentException exception) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(new CodedErrorResponse(
                        HttpStatus.CONFLICT.value(),
                        HttpStatus.CONFLICT.getReasonPhrase(),
                        "DOCUMENT_DUPLICATE",
                        exception.getMessage(),
                        OffsetDateTime.now()
                ));
        }

        @ExceptionHandler(DocumentStorageException.class)
        public ResponseEntity<ApiErrorResponse> handleDocumentStorage(
                DocumentStorageException exception
        ) {
                return buildErrorResponse(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Document storage is unavailable."
                );
        }

        @ExceptionHandler(AiServiceException.class)
        public ResponseEntity<ApiErrorResponse> handleAiService(
                AiServiceException exception
        ) {
                return buildErrorResponse(
                        exception.getStatus(),
                        exception.getMessage()
                );
        }

        @ExceptionHandler(MethodArgumentNotValidException.class)
        public ResponseEntity<ApiErrorResponse> handleValidation(MethodArgumentNotValidException exception) {
                String message = exception
                        .getBindingResult()
                        .getFieldErrors()
                        .stream()
                        .findFirst()
                        .map(error -> error.getDefaultMessage())
                        .orElse("Request validation failed.");

                return buildErrorResponse(
                        HttpStatus.BAD_REQUEST,
                        message
                );
        }

        @ExceptionHandler(HttpMessageNotReadableException.class)
        public ResponseEntity<ApiErrorResponse> handleMessageNotReadable(HttpMessageNotReadableException exception) {
                return buildErrorResponse(
                        HttpStatus.BAD_REQUEST,
                        "Malformed request body."
                );
        }
        @ExceptionHandler(InvalidResetTokenException.class)
        public ResponseEntity<CodedErrorResponse> handleInvalidResetToken(InvalidResetTokenException exception) {
                return ResponseEntity.badRequest().body(new CodedErrorResponse(
                        HttpStatus.BAD_REQUEST.value(),
                        HttpStatus.BAD_REQUEST.getReasonPhrase(),
                        "RESET_TOKEN_INVALID_OR_EXPIRED",
                        exception.getMessage(),
                        OffsetDateTime.now()
                ));
        }

        @ExceptionHandler(PasswordUnchangedException.class)
        public ResponseEntity<CodedErrorResponse> handlePasswordUnchanged(PasswordUnchangedException exception) {
                return ResponseEntity.badRequest().body(new CodedErrorResponse(
                        HttpStatus.BAD_REQUEST.value(),
                        HttpStatus.BAD_REQUEST.getReasonPhrase(),
                        "PASSWORD_UNCHANGED",
                        exception.getMessage(),
                        OffsetDateTime.now()
                ));
        }

        @ExceptionHandler(RegistrationUnavailableException.class)
        public ResponseEntity<CodedErrorResponse> handleRegistrationUnavailable(RegistrationUnavailableException exception) {
                return ResponseEntity.status(HttpStatus.CONFLICT).body(new CodedErrorResponse(
                        HttpStatus.CONFLICT.value(),
                        HttpStatus.CONFLICT.getReasonPhrase(),
                        "REGISTRATION_UNAVAILABLE",
                        exception.getMessage(),
                        OffsetDateTime.now()
                ));
        }

        @ExceptionHandler(OtpResendCooldownException.class)
        public ResponseEntity<OtpCooldownResponse> handleOtpCooldown(OtpResendCooldownException exception) {
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(
                        new OtpCooldownResponse(exception.getMessage(), exception.getResendAvailableInSeconds())
                );
        }

        public record OtpCooldownResponse(String message, long resendAvailableInSeconds) {}

        @ExceptionHandler(OtpVerificationLockedException.class)
        public ResponseEntity<OtpVerificationLockResponse> handleOtpVerificationLocked(OtpVerificationLockedException exception) {
                OtpVerificationLockResponse response =
                new OtpVerificationLockResponse(
                        exception.getMessage(),
                        exception.getLockRemainingSeconds()
                );

                return ResponseEntity
                        .status(HttpStatus.TOO_MANY_REQUESTS)
                        .body(response);
                }

        @ExceptionHandler(LoginLockedException.class)
        public ResponseEntity<LoginLockResponse> handleLoginLocked(LoginLockedException exception) {
                LoginLockResponse response = new LoginLockResponse(
                        exception.getMessage(),
                        exception.getLockRemainingSeconds()
                        );

                return ResponseEntity
                        .status(HttpStatus.TOO_MANY_REQUESTS)
                        .body(response);
        }

        @ExceptionHandler(RecallWindowExpiredException.class)
        public ResponseEntity<CodedErrorResponse> handleRecallWindowExpired(RecallWindowExpiredException exception) {
                CodedErrorResponse response = new CodedErrorResponse(
                        HttpStatus.BAD_REQUEST.value(),
                        HttpStatus.BAD_REQUEST.getReasonPhrase(),
                        exception.getCode(),
                        exception.getMessage(),
                        OffsetDateTime.now()
                );

                return ResponseEntity
                        .status(HttpStatus.BAD_REQUEST)
                        .body(response);
        }

        public record CodedErrorResponse(
                int status,
                String error,
                String code,
                String message,
                OffsetDateTime timestamp
        ) {}

        private ResponseEntity<ApiErrorResponse> buildErrorResponse(HttpStatus status, String message) {
                ApiErrorResponse response = new ApiErrorResponse(
                        status.value(),
                        status.getReasonPhrase(),
                        message,
                        OffsetDateTime.now()
                );

                return ResponseEntity
                        .status(status)
                        .body(response);
        }
}

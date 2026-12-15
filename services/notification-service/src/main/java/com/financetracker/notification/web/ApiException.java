package com.financetracker.notification.web;

import org.springframework.http.HttpStatus;

/**
 * An expected error with a safe, client-facing message, rendered as an RFC 9457 ProblemDetail
 * with a stable machine-readable {@code code} (e.g. {@code insufficient_funds}). Anything that is
 * not an ApiException is a bug and becomes a generic 500.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;

    public ApiException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public static ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }

    public static ApiException notFound(String code, String message) {
        return new ApiException(HttpStatus.NOT_FOUND, code, message);
    }

    public static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }

    /** 422: the request is well-formed but breaks a business rule (no money, over a limit...). */
    public static ApiException unprocessable(String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, code, message);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }
}

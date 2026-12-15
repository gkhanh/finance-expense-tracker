package com.financetracker.notification.messaging;

/**
 * A message that can never be processed (not JSON, missing id or fields). Retrying cannot fix
 * it, so the error handler sends it to the dead-letter topic at once instead of retrying.
 */
public class MalformedEventException extends RuntimeException {

    public MalformedEventException(String message) {
        super(message);
    }

    public MalformedEventException(String message, Throwable cause) {
        super(message, cause);
    }
}

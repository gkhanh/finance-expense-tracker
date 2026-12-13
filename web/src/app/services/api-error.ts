import { HttpErrorResponse } from '@angular/common/http';

/** The machine-readable `code` of an API error (RFC 9457 ProblemDetail), if any. */
export function apiErrorCode(error: unknown): string | null {
  return error instanceof HttpErrorResponse ? (error.error?.code ?? null) : null;
}

/** A message for the user from an API error, falling back to `fallback`. */
export function apiErrorMessage(error: unknown, fallback: string): string {
  if (!(error instanceof HttpErrorResponse)) {
    return fallback;
  }
  if (error.status === 0) {
    return 'Unable to reach the server. Please check your connection.';
  }
  const fields = error.error?.fields as Record<string, string> | undefined;
  if (fields && Object.keys(fields).length > 0) {
    return Object.values(fields)[0];
  }
  if (error.status === 429) {
    return 'Too many attempts. Please wait a moment and try again.';
  }
  return error.error?.detail ?? fallback;
}

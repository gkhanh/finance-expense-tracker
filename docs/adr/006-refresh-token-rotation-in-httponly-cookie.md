# ADR-006: Rotating refresh tokens in an HttpOnly cookie, access token in memory

- **Status:** Accepted (2026-12-13)

## Context
Access tokens live 15 minutes (ADR-005), so the browser needs a way to get new ones without
asking for the password and 2FA every 15 minutes. Whatever grants new tokens is the most
valuable thing an attacker can steal. The old app kept a 24-hour JWT in `sessionStorage`,
where any injected script could read it, and had no way to revoke it.

## Decision
- A **refresh token**: 256 random bits, valid 14 days, stored server-side **only as its
  SHA-256 hash**, sent to the browser in a cookie with `HttpOnly` (JavaScript cannot read it),
  `Secure`, `SameSite=Strict` (not sent on requests started by other sites, which stops CSRF)
  and `Path=/api/auth` (not sent to any other endpoint).
- **Rotation**: every `/api/auth/refresh` marks the presented token as used and issues a new
  one. All tokens from one login form a **family**.
- **Reuse detection**: if an already-rotated token is presented again, two parties have a
  copy (the user and a thief). We cannot know which one is which, so the **whole family is
  revoked**: both must log in again with 2FA. The event is written to the audit log.
- The **access token is kept in memory** by the web app (a JavaScript variable). A reload
  loses it, and the app silently calls `/refresh` at startup.
- Logout revokes the family; a password reset revokes every family of the user.

## Alternatives considered
- **Access token in localStorage.** Survives reloads, but any XSS can read it and send it
  anywhere.
- **Server-side sessions (session id cookie).** Simple and revocable, but every service would
  need to look up the session store on every request, which is what ADR-005 avoids.
- **Long-lived access tokens without refresh.** No way to end a stolen session.
- **Refresh without rotation.** A stolen refresh token would work for its full 14 days
  without anyone noticing.

## Consequences
- ✅ XSS cannot read the refresh token; CSRF cannot use it; a stolen copy is detected the
  first time both parties use it.
- ⚠️ Two browser tabs refreshing at the same moment look like reuse. The web app sends at most
  one refresh at a time (a shared in-flight request); tabs that still collide are logged out
  and log in again. Documented trade-off; a short grace period for the previous token is the
  usual fix if it becomes a problem.
- ⚠️ `SameSite=Strict` requires the web app and the API on the **same site**. That is why
  Nginx serves both from one origin (no CORS at all).

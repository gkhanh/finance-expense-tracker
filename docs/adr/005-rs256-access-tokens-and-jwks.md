# ADR-005: RS256 access tokens verified locally with JWKS

- **Status:** Accepted (2026-12-13)

## Context
The old app signed a 24-hour JWT with a shared secret (HS256). With more services (banking-core,
notification-service), every service must check who is calling. Options: call identity on every
request, or let each service verify tokens itself. With HS256, verifying requires the secret,
and anyone holding the secret can also **create** tokens, so every service would be able to
mint an ADMIN token.

## Decision
- identity-service signs **access tokens with RS256** (RSA private key, 2048 bits). Only
  identity-service has the private key.
- The public key is published at `GET /.well-known/jwks.json` (a JSON Web Key Set). Each
  token header carries a `kid` (key id, the key's thumbprint) naming the key that signed it.
- Other services verify tokens **locally**: signature, `exp`, `iss`, `aud`. They download the
  JWKS once and cache it, so identity-service is not on the hot path of a transfer.
- Access tokens live **15 minutes** and carry `sub` (user UUID), `roles`, `username`,
  `mfa_at` (time of the last second factor; used for step-up checks in M3) and a `jti`.
- Short-lived access tokens are paired with revocable refresh tokens (ADR-006).

## Alternatives considered
- **HS256 shared secret.** Simple, but every verifier is also a potential forger, and rotating
  the secret means redeploying every service at the same moment.
- **Opaque tokens + introspection call** to identity on every request. Instant revocation, but
  identity becomes a single point of failure and adds latency to every call.
- **Keycloak / Auth0 / Cognito.** The "buy" option and what many companies do. Building it
  teaches the mechanics; the token format (RS256 + JWKS) is the same, so switching later is
  mostly configuration.

## Consequences
- ✅ A leaked banking-core config cannot be used to forge tokens.
- ✅ Key rotation without downtime: publish the new key in the JWKS, start signing with it, and
  remove the old key after the longest token lifetime (15 min).
- ⚠️ A stolen access token stays valid until it expires (at most 15 minutes). Accepted
  trade-off for local verification; the refresh token is what gets revoked.
- ⚠️ The private key is a critical secret: a PEM file from `generate-dev-secrets.sh` locally,
  AWS SSM Parameter Store on servers (M5).

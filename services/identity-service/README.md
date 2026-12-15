# identity-service

Users, passwords, two-factor sign-in, Google sign-in, sessions and tokens. The only service that
sees a credential. Port 8081, Postgres database `identity`, Redis for rate limits.

| Package | Does |
|---|---|
| `user` | Registration, profile, the `users` table |
| `auth`, `mfa` | Password step, challenges, TOTP and emailed codes, password reset, step-up, Google |
| `token` | RS256 access tokens, JWKS, rotating refresh tokens |
| `avatar` | Profile pictures, checked by content |
| `audit` | Log of security events, read by admins |
| `closure`, `messaging` | Erases a user on `AccountClosed` from banking-core |
| `outbox` | Publishes `UserRegistered` and `UserClosed` to `identity.events` |
| `ratelimit`, `config`, `web` | Login limits in Redis, settings, error answers |

```bash
./gradlew :services:identity-service:test        # needs Docker
```

How sign-in works and why: [docs/learn/M1.md](../../docs/learn/M1.md). Settings are in
`src/main/resources/application.yml`; secrets come from `deploy/.env`.

# Workflow — Finance Tracker

## Prerequisites

- JDK 25 (Temurin) for Gradle: `export JAVA_HOME="$HOME/.jdks/temurin-25"`
  (on a Mac: `export JAVA_HOME=$(/usr/libexec/java_home -v 25)`).
- Docker (Compose v2) — the integration tests start containers with Testcontainers.
- Node 24 for the web app; Python 3 for the smoke test; `openssl` for the secrets script.

## Setup

```bash
deploy/scripts/generate-dev-secrets.sh   # creates deploy/.env and deploy/secrets/jwt-private.pem
pipx install pre-commit && pre-commit install --hook-type commit-msg --hook-type pre-commit
```

`deploy/.env` and `deploy/secrets/` are git-ignored. For Google sign-in or real email, add
`GOOGLE_CLIENT_ID` and `MAIL_*` to `deploy/.env`.

## Daily loop

Branches and commits follow the project skill
[`finance-expense-tracker-git`](../.claude/skills/finance-expense-tracker-git/SKILL.md):

1. `git switch dev && git switch -c feature/<topic>` (what it adds, no milestone number).
2. Code + tests. `./gradlew build` (Docker running) and, for the web app,
   `cd web && npx ng test --watch=false`.
3. One commit per finished feature, one per passing test suite.
4. `git switch dev && git merge --no-ff feature/...` when the slice is done, then delete the
   branch. The merge commit keeps its name and history.

## Running locally

```bash
# infrastructure only (run services from the IDE)
docker compose -f deploy/docker-compose.yml up -d --wait
# everything, behind Nginx on http://localhost:8080 (emails: http://localhost:8025)
docker compose -f deploy/docker-compose.yml --profile app up -d --build --wait
python3 deploy/scripts/smoke-test.py
docker compose -f deploy/docker-compose.yml --profile app down        # add -v to wipe data
```

## Release / deploy

Before 1.0, a finished milestone is a tag, not a release: version and CHANGELOG on `dev`, full
build with `--rerun-tasks --no-build-cache`, merge to `main`, tag `v0.Y.0`, merge back into
`dev`. From 1.0 on, releases go through a `release/X.Y` branch. Recipes are in the git skill.

M0 to M3 (0.1 to 0.4) still used release branches. Those and the merged feature branches were
deleted on 2026-12-15; the tags and merge commits keep their history.

Deployment, restore, alerts and secrets: [runbooks](runbooks/README.md).

## Troubleshooting

| Symptom | Fix |
|---|---|
| Gradle: "Unsupported class file major version" or toolchain errors | `JAVA_HOME` is not JDK 25 |
| `git mv` of a package folder fails with "Permission denied" (Windows) | The editor's Java server holds the folder open; move files one by one or close the editor |
| A Gradle test task finishes in seconds with `FROM-CACHE` | Results came from the build cache; use `--rerun-tasks --no-build-cache` to really run them |
| Compose fails with "set X in deploy/.env" | Run `deploy/scripts/generate-dev-secrets.sh` |
| banking-core started from the IDE: "permission denied" or "must be owner" in a migration | Its tables belong to `core_owner`. Set `SPRING_FLYWAY_USER=core_owner` and `SPRING_FLYWAY_PASSWORD` (`CORE_DB_OWNER_PASSWORD` in `deploy/.env`) |
| 429 with code `rate_limited` | Nginx: more than 20 requests a second (5 for sign-in) from your address, or more than 5 from one session. See `web/nginx/default.conf` |
| 503 with code `server_busy` | Nginx: too many requests in progress for that service (64; 8 for passwords). See ADR-020 |
| "Too many attempts" while testing registration | 10 per hour and address. The smoke test clears the `rl:*` keys in Redis |
| `banking-core` returns 401 for every token | identity-service is down, so its JWKS cannot be fetched; check `IDENTITY_JWKS_URI` |

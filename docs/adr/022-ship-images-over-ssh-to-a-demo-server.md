# ADR-022: Ship images over SSH to a demo server

- **Status:** Accepted (2026-12-18)

## Context
The owner wants the app online as a demo, at the lowest cost. The planned deployment (ADR-017) uses
Terraform, SSM Parameter Store, a GitHub workflow through OIDC and images in GitHub's registry, on a
4 GB server of about 35 USD a month. A 1–2 GB server can run the app with the small overlay, but it
cannot build it: Gradle alone needs more memory than the server has.

## Decision
1. **Build on the developer's computer** for the server's processor (`docker build --platform`), which
   `server.sh` reads from the server with `uname -m`. The build stages run natively
   (`FROM --platform=$BUILDPLATFORM`): a jar and static files run on any processor.
2. **Send the images over SSH** (`docker save | gzip | ssh docker load`), tagged with the commit.
3. **Make the secrets on the server** with `generate-dev-secrets.sh`; they never leave it.
4. **Reuse `deploy.sh`** on the server: same health gate and rollback as the planned deployment.
   `SERVER_SIZE=small` in `deploy/.env` adds the small overlay.
5. **A free name from sslip.io** (`1-2-3-4.sslip.io`) so that Caddy gets a real certificate without
   a domain.

## Alternatives considered
- **Build on the server.** Simple, but Gradle and Angular need 2–3 GB; the build would swap for a long
  time or be killed.
- **A registry (GHCR) and the GitHub workflow.** The way of ADR-017, and better for a team: a record of
  every image, deploys without a laptop. It needs a published package or a token on the server, and
  the AWS setup of ADR-017. Worth it once the app has real users.
- **Lightsail.** A fixed price and an address that does not change, but 7 USD a month for 1 GB and
  no free trial.

## Consequences
- ✅ One command for each step, from a clean Ubuntu server; nothing to pay for besides the server.
- ✅ The same `deploy.sh` as production, so its rollback is used and tested.
- ⚠️ Deploys need the developer's computer and send about 600 MB of images each time.
- ⚠️ The secrets exist only on the server: lose the server and the data is gone with them (no backups
  in this setup). Fine for a demo with play money, not for real money.

# ADR-017: One server with Docker Compose, deployed by commit through SSM

- **Status:** Accepted (2026-12-15)

## Context
The application must run on the internet at a price a student can pay, be updated from `main`
without manual steps, and return to the previous version by itself when an update is bad. The load
target (about 1,000 reads and 100 transfers per second) fits on little hardware.

## Decision
1. **One EC2 instance runs the same Compose file as development**, with a production overlay:
   released images, no published ports except Caddy's, HTTPS, secure cookie, JSON logs.
2. **A version is a commit.** Images are tagged with the commit id, and `deploy.sh <commit>` also
   checks out that commit on the server, so images and configuration always match.
3. **Health decides.** The script waits for every health check, then asks the public address for
   three known answers. Otherwise it starts the previous commit again.
4. **GitHub gets no key and no shell.** It proves its identity with OIDC and may run one SSM
   document, which accepts a 40-character commit id and nothing else. There is no SSH port.
5. **Caddy terminates TLS** in front of Nginx and renews certificates by itself.

## Alternatives considered
- **ECS or EKS.** Rolling updates without interruption and self-healing. But the control plane or
  the load balancer alone costs more than this server, and much of what there is to learn
  disappears behind the service. M6 shows the step to several instances.
- **SSH from GitHub Actions.** The usual tutorial. It needs an open port and a long-lived private key
  in GitHub that opens a root shell.
- **`AWS-RunShellScript`.** Works without an own document, but then a stolen workflow token can run
  anything as root.
- **Blue-green on one host.** No interruption, but twice the memory, and Kafka consumers of both
  versions would run at once.
- **Certbot next to Nginx.** One container less, plus a timer, a shared volume and a reload to maintain.

## Consequences
- ✅ The whole path was rehearsed on a laptop, including a broken version and a missing image.
- ⚠️ One machine: if it dies, the service is down until a restore (backup-restore runbook).
- ⚠️ A few seconds of errors with every release, up to 3 minutes for a version that never starts.
- ⚠️ Migrations must also work with the previous version; nothing enforces this except review.

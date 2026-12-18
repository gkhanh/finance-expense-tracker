# Runbook: deploy

Design: [design/M5.md](../design/M5.md) slice 2. Decision: [ADR-017](../adr/017-one-server-deployed-through-ssm.md).

For a demo on one small server, without Terraform or a domain, see [small-server.md](small-server.md).

**Status: the scripts were rehearsed locally (first deployment, update, broken version, missing
image). The AWS parts have not run in a real account yet.**

## First setup (once, about 30 minutes)
You need an AWS account, a domain name, the AWS CLI, Terraform and `openssl`.

1. **Server.** Costs about 35 USD a month until you destroy it.
   ```bash
   cd deploy/terraform/single-ec2
   terraform init
   terraform apply -var github_repository=<owner>/<repo>
   ```
2. **DNS.** Point an A record at `public_ip`. Wait until `nslookup <name>` shows it, or the first
   certificate request fails.
3. **Secrets.** From the repository root, with the same AWS region configured:
   ```bash
   SITE_ADDRESS=<name> IMAGE_PREFIX=ghcr.io/<owner>/<repo> deploy/scripts/store-secrets.sh
   ```
   Add `BACKUP_BUCKET` (Terraform output), and `MAIL_*` for real email. Without `MAIL_*`, emails
   stay in Mailpit on the server, so customers cannot receive codes.
   For a demo with play money also store `SANDBOX_ENABLED=true`.
   ```bash
   aws ssm put-parameter --type SecureString --name /finance-tracker/prod/MAIL_PASSWORD --value ...
   ```
4. **GitHub.** Settings → Environments → create `production`. Settings → Variables: the three
   Terraform outputs `EC2_INSTANCE_ID`, `AWS_DEPLOY_ROLE`, `AWS_REGION`, and `DEPLOY_ENABLED` = `true`.
5. **First deployment.** Actions → Deploy → Run workflow, with the full commit id of `main`. Then make the
   five packages public (GitHub → Packages), or the server cannot pull them, and run it again.

## A release
Merge to `main`. CI runs, then Deploy builds the images and starts `deploy.sh <commit>` on the
server. If the new version does not become healthy, the old one is started again and the job fails.

Expect a few seconds of errors while a service restarts. A version that never gets healthy keeps
its service down for up to 3 minutes before the old one is back.

## Go back on purpose
Actions → Deploy → Run workflow with the older commit id. On the server directly:
```bash
aws ssm start-session --target <instance-id>
sudo /opt/finance-tracker/deploy/scripts/deploy.sh <older commit>
```

### Migrations and going back
Old code must run on the new schema, because migrations are not undone. So:

| Change | Do it like this |
|---|---|
| New column | Nullable or with a default. Old code ignores it |
| Remove a column | Release 1 stops using it, release 2 drops it |
| Rename | Add the new one and write both, switch reads, drop the old one: three releases |

## Look inside
Databases and tools have no public port. Forward one through SSM:
```bash
aws ssm start-session --target <instance-id> --document-name AWS-StartPortForwardingSessionToRemoteHost \
  --parameters host=<container ip>,portNumber=3000,localPortNumber=3300
```
The container's address: `docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' finance-tracker-grafana-1`.

## Switch it all off
`terraform destroy` stops at the backup bucket on purpose. Empty it and remove `prevent_destroy`
only if the data may be lost.

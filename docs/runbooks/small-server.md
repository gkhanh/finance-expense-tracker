# Runbook: the demo on one small server

Puts the whole app on one EC2 server of 1–2 GB, from your computer, with `deploy/scripts/server.sh`.
No registry, Terraform, domain or AWS CLI is needed. Decision: [ADR-022](../adr/022-ship-images-over-ssh-to-a-demo-server.md).
Why 1 GB is enough: [learn/small-server.md](../learn/small-server.md).

**Status: rehearsed against a pretend server (Docker in Docker): setup, an ARM build, the deploy
and the check through Caddy passed, using 964 MB. It has not run on a real EC2 server yet.**

## Cost (Singapore, ap-southeast-1, approximate: check the AWS pricing pages)

| Part | Per month |
|---|---|
| t4g.small, 2 GB ARM | free trial of 750 hours a month **until 31 Dec 2026**, then about 15 USD |
| t4g.micro, 1 GB ARM | about 8 USD |
| 20 GB gp3 disk | about 2 USD, also while the server is stopped |
| Public IPv4 address | about 3.6 USD |

Nothing here is free for an account past its free tier. **Terminate** the instance when the demo is
over: a stopped one still pays for its disk.

## First setup (once, about 20 minutes)

### 1. Create the server (EC2 console)
EC2 → **Launch instance**, region Asia Pacific (Singapore):

1. **Name:** `finance-tracker`.
2. **Image:** Ubuntu Server 24.04 LTS, architecture **64-bit (Arm)**.
3. **Instance type:** `t4g.small` (or `t4g.micro` for 1 GB).
4. **Key pair:** Create new key pair → RSA, `.pem` → it downloads. Then on your computer:
   `chmod 400 ~/Downloads/<name>.pem`.
5. **Network settings → Edit:** Auto-assign public IP **Enable**, Create security group with:
   - SSH, port 22, source **My IP**
   - HTTP, port 80, source Anywhere (Let's Encrypt checks the name through it)
   - HTTPS, port 443, source Anywhere
6. **Storage:** 20 GiB gp3 (the 8 GiB default is too small for the images).
7. **Launch instance**, open it, and copy its **Public IPv4 address**.

### 2. Prepare it (from the repository on your computer)
```bash
SSH_KEY=~/Downloads/<name>.pem sh deploy/scripts/server.sh setup ubuntu@<ip>
```
Adds 2 GB swap, installs Docker, clones the repository to `/opt/finance-tracker`, and creates random
passwords on the server. It ends with the site address: `https://<ip-with-dashes>.sslip.io`.

### 3. Deploy
```bash
SSH_KEY=~/Downloads/<name>.pem sh deploy/scripts/server.sh deploy ubuntu@<ip>
```
Ships the commit you have checked out; it must be pushed to GitHub. Your computer builds the images
for the server's processor (ARM or x86, it asks the server), sends them over SSH and starts them.
The first start takes a few minutes. Then open the site address.

## A new version
Check out the commit (usually `dev`), then run step 3 again. A version that fails its health check
is replaced by the one before ([deploy.sh](../../deploy/scripts/deploy.sh)).

## Problems
- **`Permission denied (publickey)`**: wrong key file, or the user is not `ubuntu`.
- **SSH hangs**: your IP changed. Security group → inbound rule 22 → My IP again.
- **Certificate error in the browser**: port 80 is closed, or the address changed. Check the
  security group, then `ssh ... 'docker logs finance-tracker-caddy-1 | tail'`.
- **The address changed** (after a stop and start): run setup and deploy again. Setup keeps the
  passwords and only changes the site address. An Elastic IP avoids this, but costs while the
  server is stopped.
- **Emails** (sign-in codes, password resets) stay in Mailpit on the server. To read them:
  ```bash
  ssh -i <key> ubuntu@<ip> 'docker inspect -f "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}" finance-tracker-mailpit-1'
  ssh -i <key> -L 8025:<that address>:8025 ubuntu@<ip>   # then open http://localhost:8025
  ```

## Remove it
EC2 → Instances → the server → Instance state → **Terminate**. The disk goes with it. Release an
Elastic IP if you made one.

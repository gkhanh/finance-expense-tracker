# Runbook: change a secret

When: somebody who knew it leaves, it was seen in a log or a chat, or once a year as practice.

**Status: the webhook secret was rotated on the local stack on 2026-12-15 (61 end-to-end checks passed
at every step; a removed secret was refused). The rest is written from the configuration, not rehearsed.**

`store-secrets.sh` keeps what exists, so changing a value needs `--overwrite`. Do not put the value on
the command line, where the shell history keeps it:
```bash
openssl rand -hex 32 > /tmp/new && aws ssm put-parameter --overwrite --type SecureString \
  --name /finance-tracker/prod/<NAME> --value file:///tmp/new; rm /tmp/new
```
Then **deploy**, here and in every section below, means on the server:
```bash
deploy/scripts/load-secrets.sh && deploy/scripts/deploy.sh $(cat deploy/.release)
```
It loads the parameters and recreates the containers whose settings changed.

| Secret | Interruption | Section |
|---|---|---|
| `BANK_WEBHOOK_SECRET` | None | 1 |
| `JWT_PRIVATE_KEY` | None for customers | 2 |
| `CORE_DB_OWNER_PASSWORD` | Restart | Change it and deploy; the `core-owner` job sets it in Postgres |
| `*_DB_PASSWORD` | Restart | 3 |
| `REDIS_PASSWORD`, `BANK_API_KEY` | Restart | Change it and deploy: both sides read the same value |
| `GRAFANA_PASSWORD` | None | Only used for the first start. Change it inside Grafana |
| `OTP_PEPPER` | Emailed codes that are still open stop working (minutes) | Change it and deploy |
| `TOTP_ENCRYPTION_KEY` | **Never just change it** | 4 |

## 1. The bank's webhook secret
Two systems cannot change a value at the same moment. So for a while we accept both.

1. Here: `BANK_WEBHOOK_SECRET_PREVIOUS` = the old value, `BANK_WEBHOOK_SECRET` = the new one. Deploy.
2. The bank starts to sign with the new one. (The simulator reads the same parameter, so step 1 did it.)
3. Check that a deposit arrives.
4. Delete `BANK_WEBHOOK_SECRET_PREVIOUS`, deploy. **Do not forget this**: until then the old secret,
   which may be the reason for all this, still opens the door.

Was the secret stolen? Then skip the overlap. Refused webhooks are sent again by the bank, and what it
gives up on is found by the reconciliation. An attacker with the secret can create money.

## 2. The key that signs access tokens
1. `openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048` into the parameter `JWT_PRIVATE_KEY`. Deploy.
2. `docker restart finance-tracker-identity-service-1`. The key is a mounted file, and Compose does not
   see that its content changed.

Tokens signed with the old key are refused at once. The web app then asks for a new one with the
refresh cookie, which does not depend on this key, so customers notice nothing. The other services see an
unknown key id and fetch the public keys again.

## 3. A database password
```bash
docker exec -it finance-tracker-postgres-1 psql -U postgres -c '\password identity_app'
```
Type the new value, put the same one into the parameter, deploy. Open connections stay open, so the
gap between the two steps hurts only new connections.

## 4. The key that encrypts authenticator secrets
Every user's 2FA secret is encrypted with it. With another key nobody can read them, and everyone with an
authenticator app is locked out. Changing it needs code that reads with the old key and writes with
the new one, as in section 1. That code does not exist yet. The values are encrypted separately, so it can
be done row by row.

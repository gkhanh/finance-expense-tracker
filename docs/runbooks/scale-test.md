# Runbook: load test

## On your computer
```bash
deploy/scripts/load-test.sh up                  # a second copy of the stack, empty
deploy/scripts/load-test.sh run target          # about 5 minutes. Also: transfers, hot
STEPS=500,1000 deploy/scripts/load-test.sh run transfers
deploy/scripts/load-test.sh down
```
It ends with an error if a goal was missed, or if the ledger is not consistent. Stop the normal stack and other
heavy programs first, and compare only runs from the same computer. Results so far: [scaling.md](../learn/scaling.md).

## On AWS (never run yet)
Costs money while it exists, roughly 1 to 2 USD an hour. Plan an afternoon and **destroy it the same day**.

1. The images of the commit must exist: run the Deploy workflow once, see [deploy.md](deploy.md).
2. Secrets of its own:
   ```bash
   SSM_PATH=/finance-tracker/scale SITE_ADDRESS=scale.invalid IMAGE_PREFIX=ghcr.io/<owner>/<repo> \
     deploy/scripts/store-secrets.sh
   aws ssm put-parameter --type String --name /finance-tracker/scale/SANDBOX_ENABLED --value true
   ```
3. ```bash
   cd deploy/terraform/scale-test
   terraform init
   terraform apply -var github_repository=<owner>/<repo> -var commit=<full commit id>
   ```
   Then wait about ten minutes. Ready when the target group shows two healthy servers.
4. On the k6 server (`aws ssm start-session --target <k6_instance_id>`):
   ```bash
   sudo -i; . /etc/profile.d/finance-tracker.sh; cd /opt/finance-tracker
   k6() { docker run --rm --user 0 -v k6:/work -v $PWD/deploy/k6:/scripts:ro -e BASE "$@"; }
   k6 grafana/k6:2.4.0 run /scripts/provision.js
   k6 -e PROFILE=target grafana/k6:2.4.0 run /scripts/load.js
   ```
5. While it runs, look at: RDS Performance Insights (what do transactions wait for?), CPU of the servers, the number of
   servers. Stop one server in the console and count the failed requests.
6. Check the ledger from the data server with `deploy/scripts/ledger-checks.sql`.
7. Write the numbers into [scaling.md](../learn/scaling.md), next to the local ones.
8. ```bash
   terraform destroy
   aws ssm delete-parameters --names $(aws ssm get-parameters-by-path --path /finance-tracker/scale --query 'Parameters[].Name' --output text)
   ```
   Then look into the EC2 and RDS consoles. Forgotten resources are the expensive part of a load test.

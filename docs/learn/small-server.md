# The app on 1 GB, under attack

## Run it
Docker must be running. On Windows use Git Bash.

```bash
sh deploy/scripts/generate-dev-secrets.sh    # once per computer
sh deploy/scripts/small-server.sh up         # a pretend server: 900 MB, 1 GB of swap, one processor
sh deploy/scripts/small-server.sh attack     # customers, attacks, ledger check: about 5 minutes
sh deploy/scripts/small-server.sh down
```
Read one line per phase: "customers ok" is how many requests of normal customers worked during that
attack. After it come the ledger check, the crashes and the memory. The command fails when a phase has
less than 99% or 95% of the answers take more than a second. `FLOOD=1000 SWARM=1000` attacks harder.

To click through the app with the same settings, open http://localhost:8080 after:
```bash
docker compose -f deploy/docker-compose.yml -f deploy/docker-compose.small.yml --profile app up -d --build --wait
```

## Why it seemed to need 3 GB
That was mostly the sum of the limits. Measured with 200 customers: 1,750 MB, and 986 MB with
`docker-compose.small.yml`. Nearly all of it is five Java programs (four services and Kafka) that take
what a large computer offers. Smaller heaps, one garbage collection thread and a simpler compiler
save the most. About 500 MB of what is left is rarely used and sits in swap.

## What the attacks found
Customers' requests that worked, 30 seconds per attack, 10 a second from customers:

| Attack | Limit per address only | + cap on requests in progress (64) | + limit per session, password cap 16 |
|---|---|---|---|
| Flood: one address, 500/s | 100% | 100% | 100% |
| Guessing one account, 50/s | 100% | 100% | 100% |
| One password on many accounts, 50/s | not tested | 100% | 89% to 100% |
| Swarm: 500 addresses, 500/s | **4.8%**, 4 crashes | 34% | 96% to 97% |
| Same transfer sent again, 20/s | 80%, still recovering | 100% | 100% |

In the last column the attacker uses accounts of their own; before, the customers' accounts. The replayed
transfer was booked once and the ledger was correct in every run. Why the swarm got through and what
was decided: [ADR-020](../adr/020-refuse-work-at-the-edge-when-busy.md).

## Limits of this proof
- **The goal of 99% is not reached in a swarm.** The refusals come in its first seconds.
- The password cap was lowered from 16 to 8 after the 89%. That is not measured yet.
- New sign-ins are mostly refused while passwords are being tried on many accounts.
- One computer plays all the addresses. An attack that fills the network line must be stopped before
  the server, for example by Cloudflare.
- The processor here is faster than that of a free cloud server. Memory is comparable, speed is not.

**Interview:** every address stayed under its rate limit, and the service still died. Why?

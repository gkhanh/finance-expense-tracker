# ADR-020: Refuse work at the edge when a service is busy

- **Status:** Accepted (2026-12-16)

## Context
Nginx limited requests per address only. The attack test sent 500 requests a second from 500
addresses, one each per second, so every address was far below its limit. banking-core ran out of
memory and restarted four times, and 95% of the customers' requests failed.

The services run on virtual threads. There is no thread pool that fills up, so they accept every
request, and each one holds memory while it waits for a database connection.

## Decision
In `web/nginx/default.conf`:
1. **A cap on requests in progress** per service, from everybody together: 64, and 8 for requests
   that check a password. Above it, Nginx answers 503 `server_busy` at once.
2. **A limit per session** (the access token): 5 requests a second, burst 40, from any address.
3. `refresh` and `logout` do not count as password work. The web app ends the session when a refresh
   is refused, so a guessing attack would otherwise sign customers out.

## Alternatives considered
- **More memory.** Moves the point where it breaks; a bigger swarm reaches it again.
- **Platform threads (200 in Tomcat).** Also a cap, but refused requests wait in a queue instead of
  getting an answer, and it gives up virtual threads for slow calls such as the bank.
- **A semaphore in each service.** Closer to the resource, but four times the code, and the request
  has already cost memory. Worth it if services are ever called without Nginx.
- **Cloudflare or AWS WAF in front.** The real answer to a large attack, and complementary: it stops
  traffic before it fills the network line, which nothing on the server can do.

## Consequences
- ✅ The same swarm no longer crashes anything. Numbers: [small-server.md](../learn/small-server.md).
- ⚠️ The cap cannot tell customers from attackers. When it is reached, both are refused.
- ⚠️ While many passwords are being tried, new sign-ins are mostly refused. Who is signed in stays in.
- ⚠️ The numbers are per Nginx and fixed. Larger servers or more instances may need higher ones.

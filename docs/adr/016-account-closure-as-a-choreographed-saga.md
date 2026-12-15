# ADR-016: Account closure as a saga without compensation; usernames are retired

- **Status:** Accepted (2026-12-15)

## Context
Closing an account touches three services: banking-core knows the balance, identity-service the
person, notification-service the address and the feed. No transaction spans them. If identity
erased the user first and the balance then turned out not to be zero, the login would be gone
while money is left.

## Decision
1. **The service that owns the condition acts first.** The request goes to banking-core. Under the
   wallet lock it checks balance 0, no open withdrawal and not frozen, then closes the wallet and
   writes `AccountClosed` to the outbox.
2. **The others follow events**: identity erases the user and publishes `UserClosed`; banking-core
   erases its copy of the username and notification-service the address and feed.
3. **No compensation.** After step 1 nothing can refuse any more, so each step only has to succeed
   at some point: retries, then a dead letter that a person replays.
4. **A closed user's row stays, without personal data.** Its id owns ledger entries, which must be
   kept.
5. **The username is never given out again.** identity keeps a SHA-256 of it in
   `retired_usernames`. The email address becomes free.

## Alternatives considered
- **Orchestrator** (one component that calls each service and tracks the state). Easier to follow
  with many steps or with compensation. For one condition and two followers it adds a component
  and a table for nothing.
- **Identity first.** It is where the user clicks "delete my account" in most apps. It needs a
  synchronous question to banking-core, and the answer can be outdated a moment later.
- **Free the username.** This was the first plan, and a test showed the flaw. Someone who sends
  money to `@alice` from memory would pay a stranger. Also, a new `UserRegistered` could overtake
  the old `UserClosed` (other user id, other partition) and break the unique name in banking-core.
- **Delete the user row.** The ledger's owner ids would point to nobody, and the audit log too.

## Consequences
- ✅ An account with money can never be lost, and no lock or call crosses a service.
- ⚠️ For a short time the wallet is closed while the login still works. An access token works until
  it expires (15 minutes at most), but the wallet refuses everything.
- ⚠️ Other customers' statements keep the old `@name`: they are financial records.
- ⚠️ The hash is a pseudonym, not anonymous: someone who guesses a username can check it. Names are
  public inside the app anyway.
- ⚠️ A banking event that arrives in notification-service after `UserClosed` leaves an email without
  an address, which ends as `FAILED`.

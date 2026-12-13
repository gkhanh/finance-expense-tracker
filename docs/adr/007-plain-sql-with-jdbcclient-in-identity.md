# ADR-007: Plain SQL with JdbcClient in identity-service (no JPA)

- **Status:** Accepted (2026-12-13)

## Context
Most identity rules are **"check and change in one step"** rules that must hold under parallel
requests:

- a 2FA challenge allows at most 5 attempts;
- a challenge can be completed only once;
- a TOTP code is accepted only for a time step newer than the last one used;
- at most 3 emailed codes per challenge.

With an ORM, the natural code is read entity → check in Java → change field → save. Two
parallel requests both read "4 attempts", both pass the check, and both save "5": a 6th guess
slipped through. Fixing that needs pessimistic locks or optimistic-lock retries around each
rule.

## Decision
identity-service uses **Spring's `JdbcClient` with hand-written SQL**. Every rule is one atomic
statement whose `WHERE` clause *is* the rule, for example:

```sql
UPDATE auth_challenges SET attempts = attempts + 1
WHERE id = :id AND purpose = :purpose
  AND consumed_at IS NULL AND expires_at > :now AND attempts < max_attempts
RETURNING user_id, otp_hash
```

The database evaluates the condition and the change under one row lock; zero rows updated
means "rule violated". There is no read-check-write window. Schema changes are Flyway SQL
migrations, so the code and the schema are both plain SQL.

## Alternatives considered
- **Spring Data JPA (Hibernate).** Less boilerplate for CRUD, but it hides the SQL that
  matters here, and the safe version of each rule needs explicit locking anyway. Lazy loading
  and dirty checking add behaviour that is easy to get wrong in security code.
- **Spring Data JDBC.** Simpler than JPA, but still aggregate-oriented save semantics; we would
  write `@Query` SQL for every rule anyway.
- **jOOQ.** Type-safe SQL, excellent, but one more dependency and code generation step.

## Consequences
- ✅ Each security rule is visible in one SQL statement and safe under concurrency, as the
  parallel tests show (8 registrations with one email → 1 user; 6 parallel verifications of
  one code → 1 session).
- ✅ No ORM surprises (N+1 queries, lazy loading outside a transaction).
- ⚠️ More code for mapping rows to records. Acceptable for ~6 tables.
- ⚠️ banking-core may make a different choice per module; the same "rule in the WHERE
  clause" idea applies to balances (`UPDATE ... SET balance = balance - :x WHERE balance >= :x`).

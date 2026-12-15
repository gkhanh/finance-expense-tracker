# ADR-019: A separate owner for the ledger tables

- **Status:** Accepted (2026-12-15)

## Context
Triggers make the ledger append-only. But `core_app`, the role the application connects with, also
**owned** the tables, and an owner may drop its triggers. So one SQL injection, or one careless line
of code, could rewrite history and the trigger would not be there to stop it.

## Decision
1. `core_owner` owns the `core` database and its tables. Only Flyway connects with it.
2. The application connects as `core_app`. It may read and write rows, but has no `UPDATE` or
   `DELETE` on `journal_entries`, `postings` and `admin_actions`, and cannot change the schema.
3. A one-shot Compose job moves databases created before 0.6. It may run at every start.

The triggers stay. Rights stop the application; triggers also stop a person with more rights who
makes a mistake.

## Alternatives considered
- **Only the triggers.** They protect against bugs in normal statements, not against `DROP TRIGGER`.
- **Run migrations as a separate step in the pipeline.** Better: then the application never holds the
  owner's password. It needs a second way to start the service and an order between the two. Worth it
  when more than one instance starts at the same time.
- **The same for all four services.** Only `core` holds something whose history must not change.

## Consequences
- ✅ An injection in the application can no longer change or delete a booking. A test tries nine ways.
- ⚠️ **The process still has the owner's password in its environment**, because it starts Flyway. This
  protects against injection and bugs, not against somebody who can run code in the container.
- ⚠️ `core_app` can still insert a balanced but wrong entry. Reconciliation exists for that.
- ⚠️ A restore must grant `CONNECT` again, because a dump does not contain it. The restore drill found
  this before an emergency did; it now runs its checks as `core_app`.

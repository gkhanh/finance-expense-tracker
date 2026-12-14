---
name: git-workflow
description: Branching, commit cadence, versioning and release rules for this repository. Use before creating a branch, committing, merging, bumping a version, or cutting a release.
---

# Git workflow for NeoBank

The history should read like a story: each feature branch splits off `dev`, does one
thing, and merges back. Each release splits off `dev`, is stabilised, and lands on
`main` with a version tag. `git log --graph --oneline --all` shows that story.

## Branches

| Branch | Created from | Merges into | What lives there |
|---|---|---|---|
| `main` | (exists) | nothing | **Only finished, released code.** Every commit on `main` is a `--no-ff` merge of a `release/*` or `hotfix/*` branch and carries a tag `vX.Y.Z`. Never commit directly to `main`. |
| `dev` | `main` | `release/*` (by branching) | Integration branch. Always builds and passes tests. Receives `--no-ff` merges from `feature/*`. Never commit directly to `dev` except the version bump right after a release. |
| `feature/m<N>-<topic>` | `dev` | `dev` | One feature or milestone slice, e.g. `feature/m1-refresh-tokens`. Short-lived. |
| `release/X.Y` | `dev` | `main`, then back into `dev` | Stabilising a version: only bug fixes, the version number and `CHANGELOG.md`. Stays open as the `X.Y.x` maintenance line for patch releases. |
| `hotfix/X.Y.Z` | `main` | `main` and `dev` | Urgent fix to released code. |

## Versions

Semantic versioning, `MAJOR.MINOR.PATCH`. Before 1.0 each milestone is a minor version:

| Milestone | Version |
|---|---|
| M0 Foundation | 0.1 |
| M1 identity-service | 0.2 |
| M2 accounts, ledger, P2P transfers | 0.3 |
| M3 deposits and withdrawals | 0.4 |
| M4 notifications, reconciliation, back office | 0.5 |
| M5 hardening and EC2 deployment | 0.6 |
| M6 scale test (production-ready) | 1.0 |

- The version lives in the root `gradle.properties` (`version=`). On `dev` it is the next
  version with `-SNAPSHOT`, e.g. `0.2.0-SNAPSHOT`.
- A fix released from `release/X.Y` bumps PATCH: `X.Y.1`, `X.Y.2`, ... (the `X.Y.x` line).

## Commit cadence (one commit per step)

1. **Each feature finished** (it compiles and does one coherent thing): one commit,
   `feat(<scope>): <what it does>`.
2. **Each test suite passing** (a test class or group of tests for that feature, run green):
   one commit, `test(<scope>): <what is proven>`.
3. Other commits, one concern each: `fix`, `refactor`, `build`, `ci`, `docs`, `chore`.
4. Never commit a red build. Run the relevant tests before every commit.
5. Message format is Conventional Commits. Body explains *why* when it is not obvious. End
   with the attribution trailer given by the harness.

Scopes are module names: `identity`, `core`, `ledger`, `transfer`, `withdrawal`,
`notification`, `bank-sim`, `common-money`, `web`, `deploy`, `ci`.

## Recipes

Start a feature:
```bash
git switch dev && git switch -c feature/m1-refresh-tokens
```

Finish a feature (tests green):
```bash
git switch dev && git merge --no-ff feature/m1-refresh-tokens -m "Merge feature/m1-refresh-tokens into dev"
git branch -d feature/m1-refresh-tokens
```

Cut and ship a release (milestone done, `docs/learn/Mx.md` written):
```bash
git switch -c release/0.2 dev
# set version=0.2.0 in gradle.properties, update CHANGELOG.md
git commit -am "chore(release): 0.2.0"
./gradlew build                                   # must be green
git switch main && git merge --no-ff release/0.2 -m "Release 0.2.0"
git tag -a v0.2.0 -m "0.2.0: identity-service"
git switch dev && git merge --no-ff release/0.2 -m "Merge release/0.2 back into dev"
# set version=0.3.0-SNAPSHOT in gradle.properties
git commit -am "chore: start 0.3.0-SNAPSHOT"
```

Patch a released version:
```bash
git switch release/0.2            # fix, test, commit; set version=0.2.1
git switch main && git merge --no-ff release/0.2 -m "Release 0.2.1" && git tag -a v0.2.1 -m "0.2.1"
git switch dev && git merge --no-ff release/0.2 -m "Merge release/0.2 (0.2.1) back into dev"
```

## Pushing

Commit and merge locally as described. Push branches and tags to `origin` only when the
owner asks.

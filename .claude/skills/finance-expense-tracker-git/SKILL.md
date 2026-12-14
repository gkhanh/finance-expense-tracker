---
name: finance-expense-tracker-git
description: Git rules of the finance-expense-tracker repo (Finance Tracker) — dev and release branches, one commit per finished feature and per passing test suite, a minor version per milestone, release and tag steps. Use before creating a branch, committing, merging, bumping the version or cutting a release in this repo. Overrides the global git-defaults where they differ.
---

# Git rules for finance-expense-tracker

Start from the global `git-defaults` skill (commit message format, 72-character subject,
no AI attribution, checking the diff for secrets). This file holds **only what differs**,
because the owner wants the history to read like a story of milestones.

## Branches (instead of trunk-based)

| Branch | From | Merges into | Holds |
|---|---|---|---|
| `main` | – | – | Only released code. Every commit is a `--no-ff` merge of `release/*` or `hotfix/*`, tagged `vX.Y.Z`. |
| `dev` | `main` | – | Integration branch, always green. Receives `--no-ff` merges of `feature/*`. Only direct commit: the version bump after a release. |
| `feature/m<N>-<topic>` | `dev` | `dev` | One milestone or a slice of it, e.g. `feature/m3-withdrawals`. |
| `release/X.Y` | `dev` | `main`, then back into `dev` | Version number, CHANGELOG, fixes only. Stays as the `X.Y.x` patch line. |
| `hotfix/X.Y.Z` | `main` | `main` and `dev` | Urgent fix to released code. |

Merges are local `git merge --no-ff`; push and open PRs only when the owner asks.

## Commit cadence

1. Each feature finished (compiles, one coherent thing): one `feat(<scope>): ...` commit.
2. Each test suite passing: one `test(<scope>): ...` commit.
3. Anything else, one concern each: `fix`, `refactor`, `build`, `ci`, `docs`, `chore`.
4. Never commit a red build; run the relevant tests first.

Scopes are listed in the repo `CLAUDE.md`.

## Versions

One version for the whole repo (not per service), in the root `gradle.properties`
(`version=`). On `dev` it is the next version with `-SNAPSHOT`. Before 1.0 each milestone is
a minor version: M0 0.1 · M1 0.2 · M2 0.3 · M3 0.4 · M4 0.5 · M5 0.6 · M6 1.0.
Patches from `release/X.Y` bump PATCH (`X.Y.1`, ...).

`CHANGELOG.md` is written by hand per release (Keep a Changelog), because each entry is also
a milestone summary for learning; the commit history stays the detailed record.

## Recipes

```bash
# start a feature
git switch dev && git switch -c feature/m3-withdrawals

# finish it (tests green)
git switch dev && git merge --no-ff feature/m3-withdrawals -m "Merge feature/m3-withdrawals into dev"
git branch -d feature/m3-withdrawals

# release (milestone done, docs/learn/Mx.md written)
git switch -c release/0.4 dev
# version=0.4.0 in gradle.properties, CHANGELOG.md entry
git commit -am "chore(release): 0.4.0"
./gradlew build --rerun-tasks                      # must be green, tests really run
git switch main && git merge --no-ff release/0.4 -m "Release 0.4.0"
git tag -a v0.4.0 -m "0.4.0: deposits and withdrawals"
git switch dev && git merge --no-ff release/0.4 -m "Merge release/0.4 back into dev"
# version=0.5.0-SNAPSHOT
git commit -am "chore: start 0.5.0-SNAPSHOT"

# patch a release
git switch release/0.4            # fix, test, commit; version=0.4.1
git switch main && git merge --no-ff release/0.4 -m "Release 0.4.1" && git tag -a v0.4.1 -m "0.4.1"
git switch dev && git merge --no-ff release/0.4 -m "Merge release/0.4 (0.4.1) back into dev"
```

## Enforcement

`.pre-commit-config.yaml` checks commit messages locally; the CI job `commit-messages`
checks every pull request. Commits before 2026-12-14 predate the 72-character rule and are
not checked.

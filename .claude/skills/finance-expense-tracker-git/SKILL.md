---
name: finance-expense-tracker-git
description: Git rules of the finance-expense-tracker repo (Finance Tracker) — dev and short-lived feature branches, one commit per finished feature and per passing test suite, a tagged 0.x version per milestone, release branches only from 1.0. Use before creating a branch, committing, merging, bumping the version or cutting a release in this repo. Overrides the global git-defaults where they differ.
---

# Git rules for finance-expense-tracker

Start from the global `git-defaults` skill (commit message format, 72-character subject,
no AI attribution, checking the diff for secrets). This file holds **only what differs**,
because the owner wants the history to read like a story of milestones.

## Branches (instead of trunk-based)

Branches are for work in progress, tags are for versions, merge commits are for history.

| Branch | From | Merges into | Holds |
|---|---|---|---|
| `main` | – | – | The last finished milestone. Every commit is a `--no-ff` merge, tagged `vX.Y.Z`. |
| `dev` | `main` | – | Integration branch, always green. Receives `--no-ff` merges of `feature/*`. Only direct commits: the version and changelog commits of a milestone. |
| `feature/<topic>` | `dev` | `dev` | One slice of a milestone, named after what it adds, e.g. `feature/reconciliation`. **Deleted after the merge**, locally and on GitHub. |
| `release/X.Y` | `dev` | `main`, then back into `dev` | **Only from 1.0 on.** Version number, CHANGELOG, fixes. Kept while that version gets patches. |
| `hotfix/X.Y.Z` | `main` | `main` and `dev` | **Only from 1.0 on.** Urgent fix to released code; deleted after the merge. |

No milestone numbers (`m4-...`) in branch names: a reader of the history does not know them.
Never name a branch `dev/...`: Git cannot hold `dev` and `dev/0.5` at the same time.

Merges are local `git merge --no-ff`; push, delete remote branches and open PRs only when the
owner asks.

## Commit cadence

1. Each feature finished (compiles, one coherent thing): one `feat(<scope>): ...` commit.
2. Each test suite passing: one `test(<scope>): ...` commit.
3. Anything else, one concern each: `fix`, `refactor`, `build`, `ci`, `docs`, `chore`.
4. Never commit a red build; run the relevant tests first.

Scopes are listed in the repo `CLAUDE.md`.

## Versions

One version for the whole repo (not per service), in the root `gradle.properties`
(`version=`). On `dev` it is the next version with `-SNAPSHOT`.

- **0.x is development.** Each finished milestone is a tag, not a release: M0 0.1 · M1 0.2 ·
  M2 0.3 · M3 0.4 · M4 0.5 · M5 0.6. On GitHub, mark these as "pre-release".
- **1.0 is the first release** (M6 done, everything ready to ship).

`CHANGELOG.md` is written by hand per version (Keep a Changelog), because each entry is also
a milestone summary for learning; the commit history stays the detailed record.

## Recipes

```bash
# start a slice
git switch dev && git switch -c feature/reconciliation

# finish it (tests green)
git switch dev && git merge --no-ff feature/reconciliation -m "Merge feature/reconciliation into dev"
git branch -d feature/reconciliation
git push origin --delete feature/reconciliation   # only if it was pushed and the owner asked

# finish a milestone before 1.0 (docs/learn/Mx.md written)
# on dev: version=0.5.0 in gradle.properties, CHANGELOG.md entry
git commit -am "chore(release): 0.5.0"
./gradlew build --rerun-tasks --no-build-cache     # must be green, tests really run
git switch main && git merge --no-ff dev -m "Milestone 0.5.0"
git tag -a v0.5.0 -m "0.5.0: notifications, reconciliation, back office"
git switch dev && git merge --no-ff main -m "Merge v0.5.0 back into dev"
# version=0.6.0-SNAPSHOT
git commit -am "chore: start 0.6.0-SNAPSHOT"

# release from 1.0 on
git switch -c release/1.0 dev                      # version=1.0.0, CHANGELOG, fixes, full build
git switch main && git merge --no-ff release/1.0 -m "Release 1.0.0"
git tag -a v1.0.0 -m "1.0.0"
git switch dev && git merge --no-ff release/1.0 -m "Merge release/1.0 back into dev"

# patch a release (from 1.0 on)
git switch release/1.0                             # fix, test, commit; version=1.0.1
git switch main && git merge --no-ff release/1.0 -m "Release 1.0.1" && git tag -a v1.0.1 -m "1.0.1"
git switch dev && git merge --no-ff release/1.0 -m "Merge release/1.0 (1.0.1) back into dev"
```

## Enforcement

`.pre-commit-config.yaml` checks commit messages locally; the CI job `commit-messages`
checks every pull request. Commits before 2026-12-14 predate the 72-character rule and are
not checked.

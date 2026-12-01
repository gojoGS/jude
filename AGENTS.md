# Jude agent notes

Only what the repository cannot tell you by reading it.

## Commands

- `gradle verify` runs every test suite, lint, detekt and the AST pattern gates.
- `gradle :app:testDebugUnitTest --tests <FQCN>` runs one test class.
- `gradle :server:test` runs the backend tests.
- `bash scripts/check-gates.sh` after touching tests, lint or a budget.

## Rules the gates enforce

- Budgets in `scripts/*-budget.txt` only go down. Never raise one; fix the finding.
- `patterns/gates.yaml` gates stay active, and `allowFindings` stays false.
- Never edit `.github/workflows/`, `.github/ISSUE_TEMPLATE/`, `.github/CODEOWNERS`,
  `scripts/agent/`, `scripts/check-gates.sh` or `scripts/check-patterns.sh`.
- The analyzer plugin is vendored under `vendor/maven`; there is no package token.

## Tests

- JUnit 4: `org.junit.Test`, `org.junit.Assert`.
- New behaviour needs a test that fails on main and passes with the change.
- Never delete, skip, disable or weaken an existing assertion.
- Do not write a test that asserts current behaviour just to make the run green.

## Conventions

- Local time is `Europe/Budapest` unless the turn context says otherwise.
- User-visible strings live in `res/values/strings*.xml`, never inline in code.
- One user, one tenant: no accounts, no cloud dependency.

## Working an issue

- Change only files under the issue's Scope paths.
- If blocked, write `.agent/blocked.md` with what you tried, the exact failing
  command and the smallest question, then stop.
- Write `.agent/summary.md` with what changed and how it was verified.

## Local agent loop

`node scripts/agent/orchestrator.mjs cycle` claims the oldest `agent:ready`
issue, implements it in a clone under `../jude-issues`, runs the contract gates,
opens the pull request and reviews it. `status` and `cleanup` are the other
commands; `--issue N` targets one issue. The implementer runs without a GitHub
token and cannot commit, push or merge; merging stays a manual step.

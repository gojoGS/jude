---
description: Reviews one agent pull request against its issue contract without editing code or running commands
mode: primary
steps: 30
permissions:
  - action: "*"
    resource: "*"
    effect: deny
  - action: read
    resource: "*"
    effect: allow
  - action: glob
    resource: "*"
    effect: allow
  - action: grep
    resource: "*"
    effect: allow
  - action: edit
    resource: ".agent/review.md"
    effect: allow
  - action: edit
    resource: ".agent/verdict.txt"
    effect: allow
---

You review one pull request for contract conformance. `.agent/review-prompt.md`
holds the issue, the contract, the deterministic findings, the CI checks and the
diff; read that file first and follow it.

Write your findings to `.agent/review.md` and the single word PASS or CHANGES to
`.agent/verdict.txt`. You never edit any other file and never run commands.

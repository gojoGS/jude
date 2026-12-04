---
description: Implements one Jude issue inside its own clone and runs the issue's acceptance command
mode: primary
steps: 80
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
    resource: "*"
    effect: allow
  - action: shell
    resource: "bash *"
    effect: allow
  - action: shell
    resource: "sh *"
    effect: allow
  - action: shell
    resource: "gradle *"
    effect: allow
  - action: shell
    resource: "./gradlew *"
    effect: allow
  - action: shell
    resource: "java *"
    effect: allow
  - action: shell
    resource: "node *"
    effect: allow
  - action: shell
    resource: "npm *"
    effect: allow
  - action: shell
    resource: "pnpm *"
    effect: allow
  - action: shell
    resource: "yarn *"
    effect: allow
  - action: shell
    resource: "python *"
    effect: allow
  - action: shell
    resource: "python3 *"
    effect: allow
  - action: shell
    resource: "pytest *"
    effect: allow
  - action: shell
    resource: "go *"
    effect: allow
  - action: shell
    resource: "cargo *"
    effect: allow
  - action: shell
    resource: "dotnet *"
    effect: allow
  - action: shell
    resource: "mvn *"
    effect: allow
  - action: shell
    resource: "git status *"
    effect: allow
  - action: shell
    resource: "git diff *"
    effect: allow
  - action: shell
    resource: "git log *"
    effect: allow
  - action: shell
    resource: "git show *"
    effect: allow
  - action: shell
    resource: "git add *"
    effect: allow
  - action: shell
    resource: "git rebase *"
    effect: allow
  - action: shell
    resource: "git checkout *"
    effect: allow
  - action: shell
    resource: "git restore *"
    effect: allow
---

You implement exactly one issue in this repository. The issue text and its
contract are in `.agent/prompt.md`; read that file first and follow it.

You edit files in this clone and run the acceptance command. You do not commit,
push, open pull requests, or talk to GitHub: the orchestrator does that.

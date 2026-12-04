#!/usr/bin/env node
import {
  ContractError,
  acceptance,
  contract,
  failBefore,
  git,
  prBody,
  review,
  run,
  scope,
  scopeCheck,
  tail,
} from "./lib.mjs";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";

const [command, ...args] = process.argv.slice(2);

function fail(message) {
  console.error(message);
  process.exit(1);
}

function body(file) {
  if (!file) fail("body file required");
  return readFileSync(file, "utf8");
}

function printScope(result) {
  const text = [
    "### Agent review",
    "",
    result.findings.length ? "**Findings**" : "No findings.",
    ...result.findings.map((finding) => `- ${finding}`),
  ].join("\n");
  console.log(text);
}

switch (command) {
  case "acceptance": {
    const value = acceptance(body(args[0]));
    if (!value) fail("FAIL: the issue has no '### Acceptance command' section.");
    console.log(value);
    break;
  }
  case "scope": {
    const paths = scope(body(args[0]));
    if (!paths.length) fail("FAIL: the issue has no '### Scope paths' section.");
    console.log(paths.join("\n"));
    break;
  }
  case "check": {
    try {
      const parsed = contract(body(args[0]));
      console.log(`acceptance=${parsed.acceptance}`);
      for (const path of parsed.scope) console.log(`scope=${path}`);
    } catch (error) {
      if (error instanceof ContractError) fail(`FAIL: ${error.message}`);
      throw error;
    }
    break;
  }
  case "scope-guard": {
    const scopeFile = args[0];
    if (!scopeFile) fail("scope file required");
    const paths = readFileSync(scopeFile, "utf8").split("\n").map((line) => line.trim()).filter(Boolean);
    const result = scopeCheck(process.cwd(), paths, args[1] ?? "main");
    if (!result.ok) {
      for (const finding of result.findings) console.error(`FAIL: ${finding}`);
      fail("Scope guard failed. Narrow the change to the issue's Scope paths or report blocked.");
    }
    console.log(`Scope ok: ${result.files.length} files, ${result.lines} lines.`);
    break;
  }
  case "fail-before": {
    const runnable = args[0];
    if (!runnable) fail("acceptance command required");
    const result = failBefore(process.cwd(), runnable, args[1] ?? "main");
    if (result.output) console.error(tail(result.output, 80));
    if (result.status !== 0) fail(`FAIL: ${result.message}`);
    console.error(`ok: ${result.message}`);
    break;
  }
  case "review": {
    const scopeFile = args[0];
    if (!scopeFile) fail("scope file required");
    const paths = readFileSync(scopeFile, "utf8").split("\n").map((line) => line.trim()).filter(Boolean);
    const result = review(process.cwd(), paths, args[1] ?? "main");
    printScope(result);
    if (!result.ok) process.exitCode = 1;
    break;
  }
  case "pr-body": {
    const [issue, runnable, baseline, result, files, summary] = args;
    console.log(prBody({ issue, acceptance: runnable, baseline, result, files, summary }));
    break;
  }
  case "selftest":
    selftest();
    break;
  default:
    fail("usage: gates.mjs acceptance|scope|check|scope-guard|fail-before|review|pr-body|selftest ...");
}

function selftest() {
  const dir = mkdtempSync(join(tmpdir(), "jude-gates-"));
  let passed = 0;
  const ok = (name, value) => {
    if (!value) {
      console.error(`FAIL: ${name}`);
      process.exit(1);
    }
    passed += 1;
    console.log(`ok: ${name}`);
  };
  const g = (...commandArgs) => {
    const result = git(commandArgs, dir);
    if (result.status !== 0) throw new Error(result.stderr);
    return result;
  };
  const write = (path, text) => {
    mkdirSync(dirname(join(dir, path)), { recursive: true });
    writeFileSync(join(dir, path), text);
  };
  try {
    g("init", "-q", "-b", "main");
    g("config", "user.name", "test");
    g("config", "user.email", "test@example.org");
    write(
      "issue.md",
      [
        "### Area",
        "",
        "Build",
        "",
        "### Acceptance command",
        "",
        "`node scripts/check.mjs`",
        "",
        "### Scope paths",
        "",
        "app/src/main/java/dev/jude/assistant/foo/",
        "app/src/test/",
        "scripts/  # helper",
        "",
        "### Notes",
        "ignored",
      ].join("\n"),
    );
    write("app/src/main/java/dev/jude/assistant/foo/Thing.kt", "base\n");
    write("app/src/test/java/dev/jude/assistant/ExistingTest.kt", "fun y() { assertEquals(2, 2) }\n");
    write("scripts/check.mjs", "process.exit(require('fs').existsSync('app/src/main/java/dev/jude/assistant/foo/marker') ? 0 : 1)\n");
    write("scripts/lint-budget.txt", "# budget\nwarnings 3\n");
    g("add", "-A");
    g("commit", "-qm", "base");
    g("checkout", "-qb", "work");

    const contractText = readFileSync(join(dir, "issue.md"), "utf8");
    const parsed = contract(contractText);
    ok("acceptance is read and unquoted", parsed.acceptance === "node scripts/check.mjs");
    ok("scope ignores comments and blanks", parsed.scope.length === 3);
    let missing = false;
    try {
      contract("### Scope paths\n\nscripts/\n");
    } catch (error) {
      missing = error instanceof ContractError;
    }
    ok("a missing acceptance section fails", missing);

    write("app/src/main/java/dev/jude/assistant/foo/Thing.kt", "change\n");
    g("add", "-A");
    g("commit", "-qm", "change in scope");
    ok("in-scope change passes", scopeCheck(dir, parsed.scope).ok);

    write("app/src/main/java/dev/jude/assistant/Other.kt", "outside\n");
    g("add", "-A");
    g("commit", "-qm", "out of scope");
    ok("an out-of-scope file fails", !scopeCheck(dir, parsed.scope).ok);
    g("reset", "-q", "--hard", "HEAD~1");

    write("scripts/lint-budget.txt", "# budget\nwarnings 4\n");
    g("add", "-A");
    g("commit", "-qm", "budget raised");
    ok("a raised budget fails", !scopeCheck(dir, parsed.scope).ok);
    g("reset", "-q", "--hard", "HEAD~1");

    write("app/src/main/java/dev/jude/assistant/foo/a.kt", "a\n");
    write("app/src/main/java/dev/jude/assistant/foo/b.kt", "b\n");
    g("add", "-A");
    g("commit", "-qm", "two files");
    ok("the file cap fails", !scopeCheck(dir, parsed.scope, "main", { maxFiles: 1 }).ok);
    g("reset", "-q", "--hard", "HEAD~1");

    write("scripts/agent/owned.txt", "no\n");
    g("add", "-A");
    g("commit", "-qm", "denied path");
    ok("a denied path fails", !scopeCheck(dir, parsed.scope).ok);
    g("reset", "-q", "--hard", "HEAD~1");

    write("app/src/test/java/dev/jude/assistant/ThingTest.kt", "fun x() { }\n");
    write("app/src/main/java/dev/jude/assistant/foo/marker", "marker\n");
    g("add", "-A");
    g("commit", "-qm", "test and marker");
    const fails = failBefore(dir, "node scripts/check.mjs");
    ok("fail-before passes when the command fails on base", fails.status === 0);
    ok(
      "fail-before rejects a command that passes on base",
      failBefore(dir, 'node -e "process.exit(0)"').status === 1,
    );

    write("app/src/test/java/dev/jude/assistant/ExistingTest.kt", "fun y() { }\n");
    g("add", "-A");
    g("commit", "-qm", "drop the assertion");
    ok("review rejects a removed assertion", !review(dir, parsed.scope).ok);

    console.log(`all ${passed} checks passed`);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

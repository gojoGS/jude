import { spawnSync } from "node:child_process";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";

export const root = resolve(dirname(fileURLToPath(import.meta.url)), "../..");
export const isWindows = process.platform === "win32";

export function run(command, args = [], opts = {}) {
  const result = spawnSync(command, args, {
    cwd: opts.cwd ?? root,
    encoding: "utf8",
    env: opts.env ?? process.env,
    shell: opts.shell ?? false,
    input: opts.input,
    maxBuffer: 128 * 1024 * 1024,
  });
  if (result.error) throw new Error(`${command}: ${result.error.message}`);
  return {
    status: result.status ?? 1,
    stdout: result.stdout ?? "",
    stderr: result.stderr ?? "",
  };
}

export function must(result, what) {
  if (result.status !== 0) {
    throw new Error(`${what} failed (${result.status})\n${result.stdout}\n${result.stderr}`);
  }
  return result;
}

export const git = (args, cwd = root, opts = {}) => run("git", args, { cwd, ...opts });
export const sh = (command, cwd = root, opts = {}) =>
  run(command, [], { cwd, shell: true, ...opts });

// Build a single command line for cmd.exe. spawnSync's shell mode joins argv
// with spaces without quoting, which breaks any argument containing a space.
export function windowsCommand(argv) {
  return argv
    .map((arg) => {
      const clean = String(arg).replace(/"/g, "'");
      return /^[A-Za-z0-9_\-./:=#@+,]+$/.test(clean) ? clean : `"${clean}"`;
    })
    .join(" ");
}

export const gh = (args) => run("gh", args);

export function ghJson(args) {
  const out = must(gh(args), `gh ${args.join(" ")}`);
  try {
    return JSON.parse(out.stdout || "null");
  } catch {
    throw new Error(`gh ${args.join(" ")} did not return JSON`);
  }
}

export class ContractError extends Error {}

function section(body, heading) {
  const lines = body.replace(/\r\n/g, "\n").split("\n");
  const out = [];
  let on = false;
  for (const line of lines) {
    if (line === `### ${heading}`) {
      on = true;
      continue;
    }
    if (on && line.startsWith("### ")) break;
    if (on) out.push(line);
  }
  return out.join("\n");
}

export function acceptance(body) {
  const first = section(body, "Acceptance command")
    .split("\n")
    .map((line) => line.trim())
    .filter(Boolean)[0];
  return (first ?? "").replace(/^`+|`+$/g, "");
}

export function scope(body) {
  return section(body, "Scope paths")
    .split("\n")
    .map((line) => line.replace(/#.*/, "").trim())
    .filter(Boolean);
}

const RUNNABLE =
  /^(bash|sh|gradle|\.\/gradlew|java|python3?|node|npm|pnpm|yarn|pytest|go|cargo|dotnet|mvn)(\s.*)?$/;

export function contract(body) {
  const command = acceptance(body);
  if (!command) throw new ContractError("the issue has no 'Acceptance command' section");
  if (!RUNNABLE.test(command)) {
    throw new ContractError(`the acceptance value is not a runnable command: ${command}`);
  }
  const paths = scope(body);
  if (!paths.length) throw new ContractError("the issue has no 'Scope paths' section");
  for (const path of paths) {
    if (path.startsWith("/") || path.includes("..") || path.includes("\\")) {
      throw new ContractError(`scope entry must be a relative path: ${path}`);
    }
  }
  return { acceptance: command, scope: paths };
}

export const isTest = (file) => /(^|\/)src\/(test|androidTest)\//.test(file);

const ENVIRONMENT =
  /SDK location not found|Could not determine java version|not recognized as an internal|command not found/i;

export const environmental = (text) => ENVIRONMENT.test(text);

export function mergeBase(cwd, base = "main") {
  for (const ref of [`origin/${base}`, base]) {
    const result = git(["merge-base", ref, "HEAD"], cwd);
    if (result.status === 0 && result.stdout.trim()) return result.stdout.trim();
  }
  throw new Error(`no merge base with ${base}`);
}

export function changedFiles(cwd, baseSha) {
  return must(git(["diff", "--name-only", `${baseSha}...HEAD`], cwd), "git diff")
    .stdout.split("\n")
    .filter(Boolean);
}

const DENIED = [
  /^\.github\/workflows\//,
  /^\.github\/ISSUE_TEMPLATE\//,
  /^\.github\/CODEOWNERS$/,
  /^scripts\/agent\//,
  /^scripts\/check-gates\.sh$/,
  /^scripts\/check-patterns\.sh$/,
];

export function inScope(file, patterns) {
  return patterns.some((pattern) => {
    const base = pattern.replace(/\/$/, "");
    return file === base || file.startsWith(`${base}/`);
  });
}

function budgetRaises(cwd, baseSha, file) {
  const before = git(["show", `${baseSha}:${file}`], cwd);
  if (before.status !== 0) return [];
  const previous = new Map();
  for (const line of before.stdout.split("\n")) {
    const match = line.match(/^([^#\s]\S*)\s+(\d+)\s*$/);
    if (match) previous.set(match[1], Number(match[2]));
  }
  const findings = [];
  for (const line of readFileSync(join(cwd, file), "utf8").split("\n")) {
    const match = line.match(/^([^#\s]\S*)\s+(\d+)\s*$/);
    if (!match) continue;
    const [, key, value] = match;
    if (previous.has(key)) {
      if (Number(value) > previous.get(key)) {
        findings.push(`${file} raised ${key} from ${previous.get(key)} to ${value}`);
      }
    } else if (Number(value) > 0) {
      findings.push(`${file} adds ${key} at ${value}; new debt must start at 0`);
    }
  }
  return findings;
}

export function scopeCheck(cwd, scopePaths, base = "main", caps = {}) {
  const baseSha = mergeBase(cwd, base);
  const files = changedFiles(cwd, baseSha);
  const findings = [];
  if (!files.length) findings.push("the branch changes no files");
  for (const file of files) {
    if (DENIED.some((rx) => rx.test(file))) {
      findings.push(`denied path: ${file} (enforcement files are not agent-editable)`);
      continue;
    }
    if (/^scripts\/.*budget/.test(file)) findings.push(...budgetRaises(cwd, baseSha, file));
    if (file === "patterns/gates.yaml") {
      const before = git(["show", `${baseSha}:${file}`], cwd);
      if (before.status === 0) {
        const count = (text) => (text.match(/active:\s*true/g) ?? []).length;
        if (count(readFileSync(join(cwd, file), "utf8")) < count(before.stdout)) {
          findings.push("patterns/gates.yaml disables a gate");
        }
      }
    }
    if (!inScope(file, scopePaths)) findings.push(`out of scope: ${file}`);
  }
  const lines = git(["diff", "--numstat", `${baseSha}...HEAD`], cwd)
    .stdout.split("\n")
    .filter(Boolean)
    .reduce((total, line) => {
      const [added, removed] = line.split("\t");
      return total + Number(added || 0) + Number(removed || 0);
    }, 0);
  const maxFiles = caps.maxFiles ?? 20;
  const maxLines = caps.maxLines ?? 800;
  if (files.length > maxFiles) findings.push(`${files.length} files changed; the cap is ${maxFiles}`);
  if (lines > maxLines) findings.push(`${lines} lines changed; the cap is ${maxLines}`);
  return { ok: findings.length === 0, findings, files, lines, baseSha };
}

export function review(cwd, scopePaths, base = "main") {
  const scoped = scopeCheck(cwd, scopePaths, base);
  const { baseSha } = scoped;
  const findings = [...scoped.findings];

  const statuses = must(git(["diff", "--name-status", `${baseSha}...HEAD`], cwd), "git diff")
    .stdout.split("\n")
    .filter(Boolean)
    .map((line) => {
      const [status, ...rest] = line.split("\t");
      return { status, file: rest.join("\t") };
    });

  for (const { status, file } of statuses) {
    if (!isTest(file)) continue;
    if (status === "D") {
      findings.push(`deleted test file: ${file}`);
      continue;
    }
    const diff = git(["diff", "-U0", `${baseSha}...HEAD`, "--", file], cwd).stdout;
    const removed = diff
      .split("\n")
      .filter((line) => /^-[^-]/.test(line) && /assert|Assert|verify\(|expect\(/.test(line));
    if (removed.length) findings.push(`removed assertions in ${file}`);
  }

  const diff = git(["diff", "-U0", `${baseSha}...HEAD`, "--", "*.kt"], cwd).stdout;
  let file = "";
  const added = [];
  for (const line of diff.split("\n")) {
    if (line.startsWith("+++ b/")) {
      file = line.slice(6);
      continue;
    }
    if (!line.startsWith("+") || line.startsWith("+++")) continue;
    const match = line.slice(1).match(/fun ([A-Za-z0-9_]+)\(/);
    if (match) added.push({ file, name: match[1] });
  }
  for (const { file: addedFile, name } of added) {
    const hits = git(["grep", "-l", "-E", `fun ${name}\\(`, baseSha, "--", "*.kt"], cwd);
    if (hits.status !== 0) continue;
    for (let other of hits.stdout.split("\n").filter(Boolean)) {
      other = other.replace(/^[^:]+:/, "");
      if (other !== addedFile) {
        findings.push(`new function \`${name}\` in ${addedFile} already exists in ${other}`);
      }
    }
  }

  return { ok: findings.length === 0, findings, baseSha };
}

export function failBefore(cwd, command, base = "main") {
  const baseSha = mergeBase(cwd, base);
  const temp = mkdtempSync(join(tmpdir(), "jude-fail-"));
  must(git(["worktree", "add", "--detach", "--quiet", temp, baseSha], cwd), "git worktree add");
  try {
    const tests = changedFiles(cwd, baseSha).filter(isTest);
    if (tests.length) {
      const patch = git(["diff", "--binary", `${baseSha}...HEAD`, "--", ...tests], cwd);
      const applied = run("git", ["apply", "--whitespace=nowarn"], {
        cwd: temp,
        input: patch.stdout,
      });
      if (applied.status !== 0) {
        return { status: 3, message: `the test changes do not apply to the base: ${applied.stderr}` };
      }
    }
    const result = sh(command, temp);
    const output = `${result.stdout}\n${result.stderr}`;
    if (result.status === 0) {
      return {
        status: 1,
        message: "the acceptance command passes without the change; it does not exercise the fix",
        output,
      };
    }
    if (result.status === 126 || result.status === 127) {
      return { status: 3, message: `the acceptance command could not run on the base (exit ${result.status})`, output };
    }
    if (environmental(output)) {
      return { status: 3, message: "the base run failed for environmental reasons, not because of the bug", output };
    }
    return { status: 0, message: `the acceptance command fails on the base (exit ${result.status})`, output };
  } finally {
    git(["worktree", "remove", "--force", temp], cwd);
    rmSync(temp, { recursive: true, force: true });
  }
}

export function tail(text, lines = 60) {
  return text.split("\n").slice(-lines).join("\n");
}

export function prBody({ issue, acceptance, baseline, result, files, summary }) {
  const block = (file) => {
    if (!file || !existsSync(file)) return "(no output)";
    const text = readFileSync(file, "utf8");
    return text.trim() ? tail(text, 100) : "(no output)";
  };
  const text = summary && existsSync(summary) ? readFileSync(summary, "utf8").trim() : "";
  return [
    `<!-- agent-contract issue=${issue} -->`,
    "## Summary",
    "",
    text || "No summary supplied.",
    "",
    `Fixes #${issue}.`,
    "",
    "## Acceptance",
    "",
    `\`${acceptance}\``,
    "",
    "On main:",
    "",
    "```text",
    block(baseline),
    "```",
    "",
    "On this branch:",
    "",
    "```text",
    block(result),
    "```",
    "",
    "## Diff",
    "",
    "```text",
    existsSync(files) ? readFileSync(files, "utf8").trim() : "",
    "```",
  ].join("\n");
}

export function stateDir() {
  const dir = must(
    git(["rev-parse", "--path-format=absolute", "--git-common-dir"]),
    "git rev-parse --git-common-dir",
  ).stdout.trim();
  const state = join(dir, "jude-agent");
  mkdirSync(state, { recursive: true });
  return state;
}

export function loadState() {
  try {
    return JSON.parse(readFileSync(join(stateDir(), "state.json"), "utf8"));
  } catch {
    return { issues: {} };
  }
}

export function saveState(state) {
  writeFileSync(join(stateDir(), "state.json"), JSON.stringify(state, null, 2));
}

export const slug = (title) =>
  title
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "")
    .slice(0, 30);

#!/usr/bin/env node
// Local agent loop: claim an agent:ready issue, implement it in its own clone,
// run the contract gates, open a pull request, review it, and send fixes back
// until the reviewer passes or the round cap is hit.
//
// GitHub is the queue and the record. This process is the only thing holding a
// token; the implementer runs without one and the reviewer only reads.
import {
  ContractError,
  contract,
  environmental,
  failBefore,
  gh,
  ghJson,
  git,
  isWindows,
  loadState,
  must,
  prBody,
  review,
  root,
  run,
  saveState,
  scopeCheck,
  sh,
  slug,
  stateDir,
  tail,
} from "./lib.mjs";
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { join, resolve } from "node:path";

const repo = ghJson(["repo", "view", "--json", "nameWithOwner,url"]);
const repoUrl = repo.url.endsWith(".git") ? repo.url : `${repo.url}.git`;
const workRoot = process.env.JUDE_ISSUE_DIR || resolve(root, "..", "jude-issues");
const maxRounds = Number(process.env.JUDE_MAX_ROUNDS || 2);
const owner = repo.nameWithOwner.split("/")[0];
const state = loadState();
const log = (text) => console.log(text);

const args = process.argv.slice(2);
const command = args.shift() ?? "status";
const flag = args.indexOf("--issue");
const requested = flag >= 0 ? Number(args.splice(flag, 2)[1]) : null;

const entry = (number) => state.issues[String(number)];
const save = () => saveState(state);

function note(file, text) {
  const target = join(stateDir(), file);
  writeFileSync(target, text);
  return target;
}

function issue(number) {
  return ghJson([
    "issue",
    "view",
    String(number),
    "--json",
    "number,title,body,state,labels,assignees",
  ]);
}

function list(label) {
  return ghJson([
    "issue",
    "list",
    "--state",
    "open",
    "--label",
    label,
    "--limit",
    "50",
    "--json",
    "number,title,createdAt",
  ]);
}

function comment(number, body) {
  const file = note(`comment-${number}.md`, body);
  gh(["issue", "comment", String(number), "--body-file", file]);
}

function labels(number, { add = [], remove = [] } = {}) {
  for (const label of remove) gh(["issue", "edit", String(number), "--remove-label", label]);
  for (const label of add) gh(["issue", "edit", String(number), "--add-label", label]);
}

function prLabels(number, { add = [], remove = [] } = {}) {
  for (const label of remove) gh(["pr", "edit", String(number), "--remove-label", label]);
  for (const label of add) gh(["pr", "edit", String(number), "--add-label", label]);
}

function openPrs() {
  return ghJson([
    "pr",
    "list",
    "--state",
    "open",
    "--limit",
    "100",
    "--json",
    "number,headRefName,labels,title",
  ]);
}

function prFor(branch) {
  return openPrs().find((pr) => pr.headRefName === branch) ?? null;
}

function blocked(number, stage, detail) {
  const text = [
    `### Blocked at: ${stage}`,
    "",
    detail ? "```text\n" + tail(detail, 60) + "\n```" : "_No output._",
    "",
    "Fix the issue text or the environment, then apply `agent:ready` again.",
  ].join("\n");
  comment(number, text);
  labels(number, { add: ["agent:blocked"], remove: ["agent:ready", "agent:running", "agent:review"] });
  gh(["issue", "edit", String(number), "--add-assignee", owner]);
  log(`#${number}: blocked at ${stage}.`);
}

function issueBody(number) {
  const file = join(stateDir(), `issue-${number}.md`);
  if (existsSync(file)) return readFileSync(file, "utf8");
  return issue(number).body;
}

function writePrompt(dir, name, text) {
  mkdirSync(join(dir, ".agent"), { recursive: true });
  const file = join(dir, ".agent", name);
  writeFileSync(file, text);
  return file;
}

function stripTokens() {
  const env = { ...process.env };
  for (const key of [
    "GH_TOKEN",
    "GITHUB_TOKEN",
    "GH_ENTERPRISE_TOKEN",
    "GITHUB_ENTERPRISE_TOKEN",
  ]) {
    delete env[key];
  }
  return env;
}

function parseEvents(text) {
  const sessions = [];
  const parts = [];
  for (const line of text.split("\n")) {
    if (!line.startsWith("{")) continue;
    let event;
    try {
      event = JSON.parse(line);
    } catch {
      continue;
    }
    if (event.sessionID) sessions.push(event.sessionID);
    if (event.part?.text) parts.push(event.part.text);
  }
  return { session: sessions.at(-1), text: parts.join("\n").trim() };
}

function agentRun(dir, agent, promptName, title, session = null) {
  const argv = [
    "run",
    "--agent",
    agent,
    "--format",
    "json",
    "--archived",
    "--auto",
    "--title",
    title,
  ];
  if (session) argv.push("--session", session);
  argv.push(`Read .agent/${promptName} and follow it exactly.`);
  const result = run("opencode", argv, { cwd: dir, env: stripTokens(), shell: isWindows });
  const raw = `${result.stdout}\n${result.stderr}`;
  note(`agent-${title.replace(/[^a-z0-9]+/gi, "-")}.log`, raw);
  const parsed = parseEvents(result.stdout);
  return { status: result.status, raw, ...parsed };
}

function claim() {
  const ready = list("agent:ready").sort((a, b) => a.createdAt.localeCompare(b.createdAt));
  let target = requested;
  if (target === null) {
    if (!ready.length) {
      log("No issue is labelled agent:ready.");
      return null;
    }
    target = ready[0].number;
  }

  const running = list("agent:running").filter((item) => item.number !== target);
  const prs = openPrs().filter((pr) => pr.headRefName.startsWith("agent/"));
  if (running.length || prs.length) {
    log(`Queued: ${running.length} issue(s) and ${prs.length} agent PR(s) in flight.`);
    return null;
  }

  const data = issue(target);
  if (data.state !== "OPEN") {
    log(`Issue #${target} is ${data.state}.`);
    return null;
  }

  let parsed;
  try {
    parsed = contract(data.body);
  } catch (error) {
    if (!(error instanceof ContractError)) throw error;
    blocked(target, "contract", error.message);
    return null;
  }

  const branch = `agent/issue-${target}-${slug(data.title)}`;
  const dir = join(workRoot, `issue-${target}`);
  if (existsSync(dir)) {
    if (state.issues[String(target)]) {
      log(`#${target} is already claimed at ${dir}.`);
      return null;
    }
    // A clone with no state entry is left over from an interrupted run.
    rmSync(dir, { recursive: true, force: true });
  }

  mkdirSync(workRoot, { recursive: true });
  must(git(["clone", "--quiet", "--branch", "main", repoUrl, dir]), "git clone");
  git(["config", "user.name", "gojoGS"], dir);
  git(["config", "user.email", "76857171+gojoGS@users.noreply.github.com"], dir);
  must(git(["checkout", "-b", branch], dir), "git checkout");

  const baseline = sh(parsed.acceptance, dir);
  const baselineLog = note(`baseline-${target}.log`, `${baseline.stdout}\n${baseline.stderr}`);
  if (baseline.status === 0) {
    blocked(
      target,
      "baseline",
      "The acceptance command already passes on main; the issue is done or the command does not measure it.",
    );
    return null;
  }
  if (environmental(`${baseline.stdout}\n${baseline.stderr}`)) {
    blocked(
      target,
      "baseline",
      "The acceptance command could not run on main for environmental reasons, not because of the bug.",
    );
    return null;
  }

  note(`issue-${target}.md`, data.body);
  state.issues[String(target)] = {
    issue: target,
    title: data.title,
    branch,
    dir,
    round: 0,
    session: null,
    findings: "",
    baseline: baselineLog,
  };
  save();
  labels(target, { add: ["agent:running"], remove: ["agent:ready"] });
  gh(["issue", "edit", String(target), "--add-assignee", owner]);
  comment(
    target,
    `Claimed locally: branch \`${branch}\`. The acceptance command fails on main (exit ${baseline.status}).`,
  );
  log(`Claimed #${target} on ${branch} in ${dir}`);
  return state.issues[String(target)];
}

function implement(item) {
  const parsed = contract(issueBody(item.issue));
  const prompt = [
    readFileSync(join(item.dir, "scripts/agent/implement-prompt.md"), "utf8"),
    "",
    `--- ISSUE #${item.issue} ---`,
    issueBody(item.issue),
    "",
    "--- CONTRACT ---",
    `acceptance=${parsed.acceptance}`,
    ...parsed.scope.map((path) => `scope=${path}`),
  ];
  if (item.findings) prompt.push("", "--- REVIEW FINDINGS ---", item.findings);
  writePrompt(item.dir, "prompt.md", prompt.join("\n"));
  rmSync(join(item.dir, ".agent", "blocked.md"), { force: true });

  log(`Implementing #${item.issue}${item.session ? " (resuming)" : ""}...`);
  const result = agentRun(item.dir, "implementer", "prompt.md", `jude-${item.issue}-implement`, item.session);
  if (result.session) {
    item.session = result.session;
    save();
  }
  if (result.status !== 0) {
    blocked(item.issue, "implement", tail(result.raw, 80));
    return false;
  }
  const stop = join(item.dir, ".agent", "blocked.md");
  if (existsSync(stop)) {
    blocked(item.issue, "implementer", readFileSync(stop, "utf8"));
    return false;
  }
  return true;
}

function finish(item) {
  const parsed = contract(issueBody(item.issue));

  log("Scope...");
  const scoped = scopeCheck(item.dir, parsed.scope);
  if (!scoped.ok) {
    blocked(item.issue, "scope", scoped.findings.join("\n"));
    return false;
  }

  log("Fail-before...");
  const before = failBefore(item.dir, parsed.acceptance);
  if (before.status !== 0) {
    blocked(item.issue, "fail-before", `${before.message}\n${tail(before.output ?? "", 60)}`);
    return false;
  }

  log("Acceptance...");
  const result = sh(parsed.acceptance, item.dir);
  const resultLog = note(`result-${item.issue}.log`, `${result.stdout}\n${result.stderr}`);
  if (result.status !== 0) {
    blocked(item.issue, "acceptance", tail(`${result.stdout}\n${result.stderr}`, 80));
    return false;
  }

  if (git(["status", "--porcelain"], item.dir).stdout.trim()) {
    must(git(["add", "-A"], item.dir), "git add");
    must(git(["commit", "-qm", `agent: issue #${item.issue}`], item.dir), "git commit");
  }
  if (!git(["log", "origin/main..HEAD", "--oneline"], item.dir).stdout.trim()) {
    blocked(item.issue, "commit", "The agent changed nothing.");
    return false;
  }

  must(gh(["auth", "setup-git"]), "gh auth setup-git");
  const pushed = git(["push", "-u", "origin", `HEAD:${item.branch}`], item.dir);
  if (pushed.status !== 0) {
    blocked(item.issue, "push", pushed.stderr);
    return false;
  }

  const files = note(
    `files-${item.issue}.txt`,
    git(["diff", "--stat", "origin/main...HEAD"], item.dir).stdout,
  );
  const body = note(
    `pr-body-${item.issue}.md`,
    prBody({
      issue: item.issue,
      acceptance: parsed.acceptance,
      baseline: item.baseline,
      result: resultLog,
      files,
      summary: join(item.dir, ".agent", "summary.md"),
    }),
  );

  let pr = prFor(item.branch);
  if (pr) {
    const edited = gh(["pr", "edit", String(pr.number), "--body-file", body]);
    if (edited.status !== 0) {
      blocked(item.issue, "pr", edited.stderr);
      return false;
    }
  } else {
    const created = gh([
      "pr",
      "create",
      "--base",
      "main",
      "--head",
      item.branch,
      "--title",
      item.title,
      "--body-file",
      body,
    ]);
    if (created.status !== 0) {
      blocked(item.issue, "pr", `${created.stdout}\n${created.stderr}`);
      return false;
    }
    pr = prFor(item.branch);
    if (!pr) {
      blocked(item.issue, "pr", "The pull request was created but is not listed by head branch.");
      return false;
    }
  }

  item.pr = pr.number;
  save();
  prLabels(pr.number, { add: ["agent:review"], remove: ["agent:changes"] });
  labels(item.issue, { add: ["agent:review"], remove: ["agent:running", "agent:changes"] });
  log(`PR #${pr.number} ready for review.`);
  return true;
}

function reviewItem(item) {
  if (!item.pr) {
    log(`#${item.issue} has no pull request.`);
    return "blocked";
  }
  const parsed = contract(issueBody(item.issue));
  const deterministic = review(item.dir, parsed.scope);
  const checks = gh(["pr", "checks", String(item.pr)]);
  const diff = git(["diff", "origin/main...HEAD"], item.dir).stdout.slice(0, 60_000);

  const prompt = [
    readFileSync(join(item.dir, "scripts/agent/review-prompt.md"), "utf8"),
    "",
    `--- ISSUE #${item.issue} ---`,
    issueBody(item.issue),
    "",
    "--- CONTRACT ---",
    `acceptance=${parsed.acceptance}`,
    ...parsed.scope.map((path) => `scope=${path}`),
    "",
    "--- DETERMINISTIC FINDINGS ---",
    deterministic.findings.length ? deterministic.findings.map((f) => `- ${f}`).join("\n") : "none",
    "",
    "--- CI CHECKS ---",
    `${checks.stdout}${checks.stderr}`.trim() || "no checks reported",
    "",
    "--- DIFF ---",
    "```diff",
    diff,
    "```",
  ].join("\n");
  writePrompt(item.dir, "review-prompt.md", prompt);
  rmSync(join(item.dir, ".agent", "verdict.txt"), { force: true });
  rmSync(join(item.dir, ".agent", "review.md"), { force: true });

  const result = agentRun(item.dir, "reviewer", "review-prompt.md", `jude-${item.issue}-review-${(item.round ?? 0) + 1}`);
  const verdictFile = join(item.dir, ".agent", "verdict.txt");
  const verdict = existsSync(verdictFile)
    ? readFileSync(verdictFile, "utf8").trim().toUpperCase()
    : "";
  const notesFile = join(item.dir, ".agent", "review.md");
  const notes = existsSync(notesFile) ? readFileSync(notesFile, "utf8").trim() : result.text;

  item.round = (item.round ?? 0) + 1;
  const passed = deterministic.ok && result.status === 0 && verdict.startsWith("PASS");
  const body = [
    `<!-- agent-review round=${item.round} -->`,
    `Round ${item.round}. Verdict: **${passed ? "PASS" : "CHANGES"}**`,
    "",
    deterministic.findings.length
      ? deterministic.findings.map((finding) => `- ${finding}`).join("\n")
      : "- deterministic checks: none",
    "",
    notes || (verdict ? "" : "_The reviewer wrote no verdict._"),
  ].join("\n");
  must(
    gh(["pr", "comment", String(item.pr), "--body-file", note(`review-${item.issue}-${item.round}.md`, body)]),
    "gh pr comment",
  );

  if (passed) {
    item.findings = "";
    save();
    prLabels(item.pr, { add: ["agent:approved"], remove: ["agent:review", "agent:changes"] });
    labels(item.issue, { add: ["agent:approved"], remove: ["agent:review", "agent:changes"] });
    log(`#${item.issue}: review passed. Merge it when you are ready.`);
    return "approved";
  }

  item.findings = [deterministic.findings.join("\n"), notes].filter(Boolean).join("\n\n") ||
    "The reviewer asked for changes but wrote no notes.";
  save();

  if (item.round >= maxRounds) {
    prLabels(item.pr, { add: ["agent:blocked"], remove: ["agent:review"] });
    blocked(item.issue, "review", `Round ${item.round} still fails the review.\n\n${body}`);
    return "blocked";
  }

  prLabels(item.pr, { add: ["agent:changes"], remove: ["agent:review"] });
  labels(item.issue, { add: ["agent:changes"], remove: ["agent:review"] });
  log(`#${item.issue}: changes requested (round ${item.round}).`);
  return "changes";
}

function pending() {
  if (requested !== null) {
    const item = entry(requested);
    return item && (!item.pr || item.findings) ? item : null;
  }
  return Object.values(state.issues).find((item) => item.findings) ?? null;
}

function cycle() {
  const item = pending() ?? claim();
  if (!item) return;
  if (!implement(item)) return;
  if (!finish(item)) return;
  let verdict = reviewItem(item);
  while (verdict === "changes") {
    if (!implement(item)) return;
    if (!finish(item)) return;
    verdict = reviewItem(item);
  }
}

function removeClone(item) {
  if (item.dir && existsSync(item.dir)) rmSync(item.dir, { recursive: true, force: true });
  git(["worktree", "prune"], root);
}

function cleanup() {
  for (const item of Object.values(state.issues)) {
    let pr = null;
    if (item.pr) {
      const viewed = gh(["pr", "view", String(item.pr), "--json", "state,mergedAt"]);
      pr = viewed.status === 0 ? JSON.parse(viewed.stdout) : null;
    }
    if (pr?.state === "MERGED") {
      labels(item.issue, { add: ["agent:done"], remove: ["agent:review", "agent:approved", "agent:changes"] });
      comment(item.issue, `Merged in #${item.pr}.`);
      removeClone(item);
      delete state.issues[String(item.issue)];
      save();
      log(`#${item.issue}: merged, cleaned.`);
      continue;
    }
    if (pr && pr.state === "CLOSED") {
      blocked(item.issue, "pull request closed", `PR #${item.pr} was closed without merging.`);
      removeClone(item);
      delete state.issues[String(item.issue)];
      save();
      continue;
    }
    if (!pr && issue(item.issue).state !== "OPEN") {
      removeClone(item);
      delete state.issues[String(item.issue)];
      save();
      log(`#${item.issue}: issue closed, cleaned.`);
    }
  }
}

function status() {
  const ready = list("agent:ready");
  const running = list("agent:running");
  const prs = openPrs().filter((pr) => pr.headRefName.startsWith("agent/"));
  log(`ready: ${ready.length}  running: ${running.length}  agent PRs: ${prs.length}`);
  for (const item of Object.values(state.issues)) {
    log(
      `#${item.issue} ${item.branch} round=${item.round ?? 0} pr=${item.pr ?? "-"} ` +
        `session=${item.session ?? "-"} dir=${item.dir}`,
    );
  }
}

try {
  if (command === "status") {
    status();
  } else if (command === "claim") {
    const item = claim();
    if (item) log(JSON.stringify({ issue: item.issue, branch: item.branch, dir: item.dir }));
  } else if (["implement", "finish", "review"].includes(command)) {
    const item = entry(requested ?? Object.keys(state.issues).at(-1));
    if (!item) throw new Error("no claimed issue");
    if (command === "implement" && implement(item)) log("implemented");
    if (command === "finish") finish(item);
    if (command === "review") reviewItem(item);
  } else if (command === "cycle") {
    cycle();
  } else if (command === "cleanup") {
    cleanup();
  } else {
    log("usage: orchestrator.mjs status|claim|implement|finish|review|cycle|cleanup [--issue N]");
  }
} catch (error) {
  console.error(error.message);
  process.exit(1);
}

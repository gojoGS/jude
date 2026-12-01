#!/usr/bin/env node
// Local agent loop driven by hand. Each issue gets a worktree and a named
// OpenCode session you can open, talk to and resume; the commands here prepare
// the worktree, run the contract gates, publish the branch and merge it.
//
// GitHub is the queue and the record. Only this process holds the token.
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
  windowsCommand,
} from "./lib.mjs";
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { join } from "node:path";

const repo = ghJson(["repo", "view", "--json", "nameWithOwner,url"]);
const owner = repo.nameWithOwner.split("/")[0];
const workRoot = process.env.JUDE_WORKTREE_DIR || join(root, ".worktrees");
const state = loadState();
const log = (text) => console.log(text);

const args = process.argv.slice(2);
const command = args.shift() ?? "status";
const flag = args.indexOf("--issue");
const requested = flag >= 0 ? Number(args.splice(flag, 2)[1]) : null;

const entry = (number) => state.issues[String(number)];
const save = () => saveState(state);
const implSession = (number) => `ses_issue${number}_impl`;
const reviewSession = (number) => `ses_issue${number}_review`;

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
    "number,title,body,state,labels",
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
  gh(["issue", "comment", String(number), "--body-file", note(`comment-${number}.md`, body)]);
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

function issueBody(number) {
  const file = join(stateDir(), `issue-${number}.md`);
  return existsSync(file) ? readFileSync(file, "utf8") : issue(number).body;
}

function write(dir, name, text) {
  mkdirSync(join(dir, ".agent"), { recursive: true });
  return writeFileSync(join(dir, ".agent", name), text);
}

function blocked(number, stage, detail) {
  comment(
    number,
    [
      `### Blocked at: ${stage}`,
      "",
      detail ? "```text\n" + tail(detail, 60) + "\n```" : "_No output._",
      "",
      "Fix the issue text or the environment, then run `launch` again.",
    ].join("\n"),
  );
  labels(number, { add: ["agent:blocked"], remove: ["agent:running", "agent:review"] });
  log(`#${number}: blocked at ${stage}.`);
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

function agentRun(dir, agent, promptName, title, session) {
  const argv = ["run", "--agent", agent, "--format", "json", "--auto", "--title", title];
  if (session) argv.push("--session", session);
  argv.push(`Read .agent/${promptName} and follow it exactly.`);
  const env = {
    ...stripTokens(),
    GIT_EDITOR: "true",
    GIT_SEQUENCE_EDITOR: "true",
  };
  const result = isWindows
    ? run(windowsCommand(["opencode", ...argv]), [], { cwd: dir, env, shell: true })
    : run("opencode", argv, { cwd: dir, env });
  const raw = `${result.stdout}\n${result.stderr}`;
  note(`agent-${title.replace(/[^a-z0-9]+/gi, "-")}.log`, raw);
  return { status: result.status, raw, ...parseEvents(result.stdout) };
}

function promptFile(name) {
  return readFileSync(join(root, "scripts", "agent", name), "utf8");
}

function contractFor(item) {
  return contract(issueBody(item.issue));
}

function rebaseInProgress(dir) {
  const gitDir = git(["rev-parse", "--path-format=absolute", "--git-dir"], dir).stdout.trim();
  return existsSync(join(gitDir, "rebase-merge")) || existsSync(join(gitDir, "rebase-apply"));
}

function launch(item) {
  const data = issue(item);
  if (data.state !== "OPEN") throw new Error(`#${item} is ${data.state}.`);
  const existing = entry(item);
  if (existing) {
    log(`#${item} is already launched at ${existing.dir}.`);
    log(`open: cd "${existing.dir}" && opencode --session ${implSession(item)}`);
    return;
  }

  let parsed;
  try {
    parsed = contract(data.body);
  } catch (error) {
    if (!(error instanceof ContractError)) throw error;
    blocked(item, "contract", error.message);
    return;
  }

  const branch = `agent/issue-${item}-${slug(data.title)}`;
  const dir = join(workRoot, `issue-${item}`);
  mkdirSync(workRoot, { recursive: true });

  must(git(["fetch", "--quiet", "origin", "main"]), "git fetch");
  if (existsSync(dir)) rmSync(dir, { recursive: true, force: true });
  git(["worktree", "prune"], root);
  git(["branch", "-D", branch], root);
  must(git(["worktree", "add", "--quiet", "-b", branch, dir, "origin/main"]), "git worktree add");

  note(`issue-${item}.md`, data.body);
  const base = sh(parsed.acceptance, dir);
  const baseline = note(`baseline-${item}.log`, `${base.stdout}\n${base.stderr}`);
  if (base.status === 0) {
    git(["worktree", "remove", "--force", dir], root);
    git(["branch", "-D", branch], root);
    blocked(
      item,
      "baseline",
      "The acceptance command already passes on main; the issue is done or the command does not measure it.",
    );
    return;
  }
  if (environmental(`${base.stdout}\n${base.stderr}`)) {
    git(["worktree", "remove", "--force", dir], root);
    git(["branch", "-D", branch], root);
    blocked(
      item,
      "baseline",
      "The acceptance command could not run on main for environmental reasons, not because of the bug.",
    );
    return;
  }

  write(
    dir,
    "launch.md",
    [
      promptFile("implement-prompt.md"),
      "",
      `--- ISSUE #${item} ---`,
      data.body,
      "",
      "--- CONTRACT ---",
      `acceptance=${parsed.acceptance}`,
      ...parsed.scope.map((path) => `scope=${path}`),
      "",
      "--- FIRST TURN ---",
      "Investigate only. Do not edit source files in this turn; the only file you",
      "may write is .agent/analysis.md. The summary rule above applies once you",
      "implement, not now.",
      "",
      "Report back, in this order:",
      "1. Where the acceptance command fails, and the output that shows it.",
      "2. The root cause, traced to the file and line responsible.",
      "3. The smallest change that fixes it, and which existing helper does the work.",
      "4. The test you will add or change, and why it fails today.",
      "5. Anything in the issue that is wrong, ambiguous or out of scope.",
      "",
      "Then stop and wait. I approve or correct the plan before you implement.",
    ].join("\n"),
  );

  state.issues[String(item)] = {
    issue: item,
    title: data.title,
    branch,
    dir,
    round: 0,
    pr: null,
    findings: "",
    baseline,
  };
  save();
  labels(item, { add: ["agent:running"], remove: ["agent:ready", "agent:blocked"] });
  gh(["issue", "edit", String(item), "--add-assignee", owner]);

  log(`Investigating #${item}...`);
  const result = agentRun(dir, "implementer", "launch.md", `#${item} ${data.title}`, implSession(item));
  if (result.status !== 0) {
    blocked(item, "launch", tail(result.raw, 80));
    return;
  }
  if (result.text) log(`\n${result.text}\n`);

  comment(
    item,
    `Launched locally: \`${branch}\`. The acceptance command fails on main (exit ${base.status}). ` +
      `Analysis is in the session; implementation follows approval.`,
  );
  log("");
  log(`worktree: ${dir}`);
  log(`branch:   ${branch}`);
  log(`session:  ${implSession(item)}`);
  log(`open:     cd "${dir}" && opencode --session ${implSession(item)}`);
}

function publish(item) {
  const record = entry(item);
  if (!record) throw new Error(`#${item} is not launched. Run launch first.`);
  if (rebaseInProgress(record.dir)) {
    throw new Error("A rebase is in progress; finish it in the session, then run publish.");
  }
  const parsed = contractFor(record);

  log("Scope...");
  const scoped = scopeCheck(record.dir, parsed.scope);
  if (!scoped.ok) {
    blocked(item, "scope", scoped.findings.join("\n"));
    return;
  }

  log("Fail-before...");
  const before = failBefore(record.dir, parsed.acceptance);
  if (before.status !== 0) {
    blocked(item, "fail-before", `${before.message}\n${tail(before.output ?? "", 60)}`);
    return;
  }

  log("Acceptance...");
  const result = sh(parsed.acceptance, record.dir);
  const resultLog = note(`result-${item}.log`, `${result.stdout}\n${result.stderr}`);
  if (result.status !== 0) {
    blocked(item, "acceptance", tail(`${result.stdout}\n${result.stderr}`, 80));
    return;
  }

  if (git(["status", "--porcelain"], record.dir).stdout.trim()) {
    must(git(["add", "-A"], record.dir), "git add");
    must(git(["commit", "-qm", `agent: issue #${item}`], record.dir), "git commit");
  }
  if (!git(["log", "origin/main..HEAD", "--oneline"], record.dir).stdout.trim()) {
    throw new Error("Nothing to publish: the branch has no commits.");
  }

  must(gh(["auth", "setup-git"]), "gh auth setup-git");
  let pushed = git(["push", "-u", "origin", `HEAD:${record.branch}`], record.dir);
  if (pushed.status !== 0 && /non-fast-forward|fetch first|rejected/i.test(pushed.stderr)) {
    log("Remote branch moved; force-with-lease...");
    pushed = git(
      ["push", "--force-with-lease", "-u", "origin", `HEAD:${record.branch}`],
      record.dir,
    );
  }
  if (pushed.status !== 0) {
    blocked(item, "push", `${pushed.stdout}\n${pushed.stderr}`);
    return;
  }

  const body = note(
    `pr-body-${item}.md`,
    prBody({
      issue: item,
      acceptance: parsed.acceptance,
      baseline: record.baseline,
      result: resultLog,
      files: note(
        `files-${item}.txt`,
        git(["diff", "--stat", "origin/main...HEAD"], record.dir).stdout,
      ),
      summary: join(record.dir, ".agent", "summary.md"),
    }),
  );

  let pr = prFor(record.branch);
  if (pr) {
    const edited = gh(["pr", "edit", String(pr.number), "--body-file", body]);
    if (edited.status !== 0) throw new Error(edited.stderr);
  } else {
    const created = gh([
      "pr",
      "create",
      "--base",
      "main",
      "--head",
      record.branch,
      "--title",
      record.title,
      "--body-file",
      body,
    ]);
    if (created.status !== 0) throw new Error(`${created.stdout}\n${created.stderr}`);
    pr = prFor(record.branch);
  }

  record.pr = pr.number;
  save();
  prLabels(pr.number, { add: ["agent:review"], remove: ["agent:changes"] });
  labels(item, { add: ["agent:review"], remove: ["agent:running", "agent:changes"] });
  log(`PR #${pr.number} updated from ${record.branch}.`);
}

function reviewItem(item) {
  const record = entry(item);
  if (!record) throw new Error(`#${item} is not launched.`);
  if (!record.pr) throw new Error(`#${item} has no pull request; run publish first.`);
  const parsed = contractFor(record);
  const deterministic = review(record.dir, parsed.scope);
  const checks = gh(["pr", "checks", String(record.pr)]);
  const diff = git(["diff", "origin/main...HEAD"], record.dir).stdout.slice(0, 60_000);
  const round = (record.round ?? 0) + 1;

  write(
    record.dir,
    "review-input.md",
    [
      promptFile("review-prompt.md"),
      "",
      `--- ISSUE #${item} ---`,
      issueBody(item),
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
      "--- ROUND ---",
      `Round ${round} of this pull request. If you reviewed an earlier round, check`,
      "each finding you raised then is addressed before you approve.",
      "",
      "--- DIFF ---",
      "```diff",
      diff,
      "```",
    ].join("\n"),
  );
  rmSync(join(record.dir, ".agent", "verdict.txt"), { force: true });
  rmSync(join(record.dir, ".agent", "review.md"), { force: true });

  log(`Reviewing #${item} (round ${round})...`);
  const result = agentRun(
    record.dir,
    "reviewer",
    "review-input.md",
    `#${item} review`,
    reviewSession(item),
  );
  const verdictFile = join(record.dir, ".agent", "verdict.txt");
  const verdict = existsSync(verdictFile) ? readFileSync(verdictFile, "utf8").trim().toUpperCase() : "";
  const notesFile = join(record.dir, ".agent", "review.md");
  const notes = existsSync(notesFile) ? readFileSync(notesFile, "utf8").trim() : result.text;
  if (!verdict) {
    throw new Error("The reviewer wrote no verdict; nothing was labelled. Read the session and retry.");
  }

  record.round = round;
  const passed = deterministic.ok && result.status === 0 && verdict.startsWith("PASS");
  record.verdict = passed ? "PASS" : "CHANGES";
  record.findings = [deterministic.findings.join("\n"), notes].filter(Boolean).join("\n\n");
  save();

  const body = [
    `<!-- agent-review round=${round} -->`,
    `Round ${round}. Verdict: **${record.verdict}**`,
    "",
    deterministic.findings.length
      ? deterministic.findings.map((finding) => `- ${finding}`).join("\n")
      : "- deterministic checks: none",
    "",
    notes || "_The reviewer wrote no notes._",
  ].join("\n");
  must(
    gh(["pr", "comment", String(record.pr), "--body-file", note(`review-${item}-${round}.md`, body)]),
    "gh pr comment",
  );

  if (passed) {
    prLabels(record.pr, { add: ["agent:approved"], remove: ["agent:review", "agent:changes"] });
    labels(item, { add: ["agent:approved"], remove: ["agent:review", "agent:changes"] });
    log(`#${item}: approved. Run merge when you are ready.`);
    return;
  }

  prLabels(record.pr, { add: ["agent:changes"], remove: ["agent:review"] });
  labels(item, { add: ["agent:changes"], remove: ["agent:review"] });
  log(`#${item}: changes requested. Run respond to send them back to the implementer.`);
}

function respond(item) {
  const record = entry(item);
  if (!record) throw new Error(`#${item} is not launched.`);
  if (record.verdict === "PASS") throw new Error(`#${item} is already approved; run merge.`);
  if (!record.findings) throw new Error(`#${item} has no review findings. Run review first.`);

  write(
    record.dir,
    "respond.md",
    [
      promptFile("implement-prompt.md"),
      "",
      `--- ISSUE #${item} ---`,
      issueBody(item),
      "",
      "--- REVIEW FINDINGS ---",
      record.findings,
      "",
      "--- THIS TURN ---",
      "Address each finding above. Change only what the findings require and keep",
      "the change inside the issue's scope. Run the acceptance command. Do not",
      "commit and do not push; nothing is sent until I run publish.",
      "",
      "Update .agent/summary.md with what changed for this round.",
    ].join("\n"),
  );

  log(`Responding to review on #${item}...`);
  const result = agentRun(
    record.dir,
    "implementer",
    "respond.md",
    `#${item} ${record.title}`,
    implSession(item),
  );
  if (result.status !== 0) throw new Error(tail(result.raw, 80));
  if (result.text) log(`\n${result.text}\n`);
  log(`Done. Read the session, then run publish.`);
  log(`open: opencode --session ${implSession(item)}`);
}

function rebase(item) {
  const record = entry(item);
  if (!record) throw new Error(`#${item} is not launched.`);
  if (rebaseInProgress(record.dir)) throw new Error("A rebase is already in progress.");

  must(git(["fetch", "--quiet", "origin", "main"], record.dir), "git fetch");
  const result = git(["rebase", "origin/main"], record.dir);
  if (result.status === 0) {
    log(`#${item} rebased onto origin/main. Run publish to push it.`);
    return;
  }

  write(
    record.dir,
    "rebase.md",
    [
      promptFile("implement-prompt.md"),
      "",
      `--- ISSUE #${item} ---`,
      issueBody(item),
      "",
      "--- REBASE ---",
      "The rebase onto origin/main stopped on conflicts:",
      "",
      "```text",
      tail(`${result.stdout}\n${result.stderr}`, 40),
      "```",
      "",
      "Resolve the conflicts, `git add` the files, and run `git rebase --continue`",
      "until the rebase finishes. Then run the acceptance command and write",
      ".agent/summary.md. Do not commit new work and do not push.",
    ].join("\n"),
  );
  log("Conflicts; handing them to the implementer session...");
  const session = agentRun(
    record.dir,
    "implementer",
    "rebase.md",
    `#${item} ${record.title}`,
    implSession(item),
  );
  if (session.status !== 0) throw new Error(tail(session.raw, 80));
  log(`Rebase finished. Run publish to push.`);
}

function merge(item) {
  const record = entry(item);
  if (!record) throw new Error(`#${item} is not launched.`);
  if (!record.pr) throw new Error(`#${item} has no pull request.`);

  const viewed = gh(["pr", "view", String(record.pr), "--json", "state,mergeable,reviewDecision"]);
  if (viewed.status !== 0) throw new Error(viewed.stderr);
  const pr = JSON.parse(viewed.stdout);
  if (pr.state !== "OPEN") throw new Error(`PR #${record.pr} is ${pr.state}.`);
  if (record.verdict !== "PASS") {
    log(`warning: the last review was ${record.verdict ?? "not run"}. Merging anyway.`);
  }

  const merged = gh(["pr", "merge", String(record.pr), "--squash"]);
  if (merged.status !== 0) throw new Error(`${merged.stdout}\n${merged.stderr}`);

  removeWorktree(record);
  git(["push", "--quiet", "origin", "--delete", record.branch], root);
  labels(item, {
    add: ["agent:done"],
    remove: ["agent:review", "agent:approved", "agent:changes", "agent:running"],
  });
  comment(item, `Merged in #${record.pr}.`);
  delete state.issues[String(item)];
  save();
  log(`#${item}: merged as PR #${record.pr}, branch and worktree removed.`);
}

function removeWorktree(record) {
  if (record.dir && existsSync(record.dir)) {
    git(["worktree", "remove", "--force", record.dir], root);
    if (existsSync(record.dir)) rmSync(record.dir, { recursive: true, force: true });
  }
  git(["worktree", "prune"], root);
  if (record.branch) git(["branch", "-D", record.branch], root);
}

function cleanup() {
  for (const record of Object.values(state.issues)) {
    let pr = null;
    if (record.pr) {
      const viewed = gh(["pr", "view", String(record.pr), "--json", "state"]);
      pr = viewed.status === 0 ? JSON.parse(viewed.stdout) : null;
    }
    if (pr?.state === "MERGED") {
      labels(record.issue, {
        add: ["agent:done"],
        remove: ["agent:review", "agent:approved", "agent:changes"],
      });
      comment(record.issue, `Merged in #${record.pr}.`);
      removeWorktree(record);
      delete state.issues[String(record.issue)];
      save();
      log(`#${record.issue}: merged, cleaned.`);
      continue;
    }
    if (pr?.state === "CLOSED") {
      blocked(record.issue, "pull request closed", `PR #${record.pr} was closed without merging.`);
      removeWorktree(record);
      delete state.issues[String(record.issue)];
      save();
      continue;
    }
    if (!pr && issue(record.issue).state !== "OPEN") {
      removeWorktree(record);
      delete state.issues[String(record.issue)];
      save();
      log(`#${record.issue}: issue closed, cleaned.`);
    }
  }
}

function status() {
  const ready = list("agent:ready");
  const running = list("agent:running");
  log(`ready: ${ready.length}  running: ${running.length}`);
  for (const record of Object.values(state.issues)) {
    log(
      `#${record.issue} ${record.branch} round=${record.round ?? 0} ` +
        `pr=${record.pr ?? "-"} last=${record.verdict ?? "-"} worktree=${record.dir}`,
    );
  }
}

try {
  if (requested === null && !["status", "cleanup"].includes(command)) {
    throw new Error("--issue N is required.");
  }
  if (command === "status") status();
  else if (command === "launch") launch(requested);
  else if (command === "publish") publish(requested);
  else if (command === "review") reviewItem(requested);
  else if (command === "respond") respond(requested);
  else if (command === "rebase") rebase(requested);
  else if (command === "merge") merge(requested);
  else if (command === "cleanup") cleanup();
  else {
    log("usage: orchestrator.mjs launch|publish|review|respond|rebase|merge|status|cleanup --issue N");
  }
} catch (error) {
  console.error(error.message);
  process.exit(1);
}

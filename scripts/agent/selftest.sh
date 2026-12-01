#!/usr/bin/env bash
# Self-test for the issue contract, the scope guard and fail-before.
# Builds a throwaway repository; no network, no Gradle, no Android SDK.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
root=$(mktemp -d)
trap 'rm -rf "$root"' EXIT

pass=0
check() {
  local name=$1
  shift
  if "$@"; then
    pass=$((pass + 1))
    echo "ok: $name"
  else
    echo "FAIL: $name"
    exit 1
  fi
}

cd "$root"
git init -q -b main
git config user.name test
git config user.email test@example.org

cat >issue.md <<'EOF'
### Area

Build, CI, or developer tooling

### Acceptance command

`bash scripts/thing.sh --check`

### Scope paths

app/src/main/java/dev/jude/assistant/foo/
app/src/test/
scripts/  # helper

### Something else

Ignored prose.
EOF

check "acceptance is read and unquoted" \
  test "$(bash "$here/contract.sh" acceptance issue.md)" = "bash scripts/thing.sh --check"

check "scope ignores comments and blanks" \
  test "$(bash "$here/contract.sh" scope issue.md | wc -l)" -eq 3

check "check mode lists the contract" \
  bash -c "bash '$here/contract.sh' check issue.md | grep -q '^acceptance=bash'"

if bash "$here/contract.sh" check <(echo "### Scope paths") >/dev/null 2>&1; then
  echo "FAIL: a missing acceptance section was accepted"
  exit 1
fi
pass=$((pass + 1))
echo "ok: a missing acceptance section fails"

mkdir -p app/src/main/java/dev/jude/assistant/foo scripts app/src/test/java/dev/jude/assistant
echo "base" >app/src/main/java/dev/jude/assistant/foo/Thing.kt
echo "#!/bin/sh" >scripts/thing.sh
printf 'class ExistingTest { fun y() { assertEquals(2, 2) } }\n' >app/src/test/java/dev/jude/assistant/ExistingTest.kt
printf '# budget\nwarnings 3\n' >scripts/lint-budget.txt
git add -A
git commit -qm base
git checkout -qb work

scope_file=$(mktemp)
bash "$here/contract.sh" scope issue.md >"$scope_file"

echo "change" >app/src/main/java/dev/jude/assistant/foo/Thing.kt
git add -A
git commit -qm "change in scope"
check "in-scope change passes" bash "$here/scope-guard.sh" "$scope_file" main

echo "outside" >app/src/main/java/dev/jude/assistant/Other.kt
git add -A
git commit -qm "out of scope"
if bash "$here/scope-guard.sh" "$scope_file" main >/dev/null 2>&1; then
  echo "FAIL: an out-of-scope file passed"
  exit 1
fi
pass=$((pass + 1))
echo "ok: an out-of-scope file fails"
git reset -q --hard HEAD~1

printf '# budget\nwarnings 4\n' >scripts/lint-budget.txt
git add -A
git commit -qm "budget raised"
if bash "$here/scope-guard.sh" "$scope_file" main >/dev/null 2>&1; then
  echo "FAIL: a raised budget passed"
  exit 1
fi
pass=$((pass + 1))
echo "ok: a raised budget fails"
git reset -q --hard HEAD~1

# fail-before: adding a test plus a non-test marker; the command needs the marker.
printf 'test\n' >app/src/test/java/dev/jude/assistant/ThingTest.kt
echo "marker" >app/src/main/java/dev/jude/assistant/foo/marker
git add -A
git commit -qm "test and marker"
FAIL_BEFORE_OUT="$(mktemp)" bash "$here/fail-before.sh" "test -f app/src/main/java/dev/jude/assistant/foo/marker" main
pass=$((pass + 1))
echo "ok: fail-before passes when the command fails on base"

if FAIL_BEFORE_OUT="$(mktemp)" bash "$here/fail-before.sh" "true" main >/dev/null 2>&1; then
  echo "FAIL: a command that passes on base was accepted"
  exit 1
fi
pass=$((pass + 1))
echo "ok: fail-before rejects a command that passes on base"

printf 'class ReviewTest { fun x() { assertEquals(1, 1) } }\n' >app/src/test/java/dev/jude/assistant/ReviewTest.kt
git add -A
git commit -qm "add a test"
check "review passes a clean branch" bash "$here/review.sh" "$scope_file" main

printf 'class ExistingTest { fun y() { Unit } }\n' >app/src/test/java/dev/jude/assistant/ExistingTest.kt
git add -A
git commit -qm "drop the assertion"
if bash "$here/review.sh" "$scope_file" main; then
  echo "FAIL: a removed assertion passed review"
  exit 1
fi
pass=$((pass + 1))
echo "ok: review rejects a removed assertion"

echo "all $pass checks passed"

#!/usr/bin/env bash
# Self-test for the agent review rubric.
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

mkdir -p app/src/test/java/dev/jude/assistant
printf 'class ExistingTest { fun y() { assertEquals(2, 2) } }\n' >app/src/test/java/dev/jude/assistant/ExistingTest.kt
git add -A
git commit -qm base
git checkout -qb work

printf 'class ReviewTest { fun x() { assertEquals(1, 1) } }\n' >app/src/test/java/dev/jude/assistant/ReviewTest.kt
git add -A
git commit -qm "add a test"
check "review passes a clean branch" bash "$here/review.sh" main

printf 'class ExistingTest { fun y() { Unit } }\n' >app/src/test/java/dev/jude/assistant/ExistingTest.kt
git add -A
git commit -qm "drop the assertion"
if bash "$here/review.sh" main; then
  echo "FAIL: a removed assertion passed review"
  exit 1
fi
pass=$((pass + 1))
echo "ok: review rejects a removed assertion"

echo "all $pass checks passed"

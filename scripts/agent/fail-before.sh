#!/usr/bin/env bash
# Prove the acceptance command fails on the base branch.
#
# Arguments: <acceptance-command> [base-ref]
# Environment: FAIL_BEFORE_OUT (log path)
#
# The branch's test files are applied to a clean base worktree and the command is
# run there. If it passes without the production change, the test does not
# exercise the fix: either the change is unnecessary or the test is wrong. Both
# are reasons to stop, not to merge.
set -euo pipefail

command=${1:?acceptance command required}
base=${2:-${GITHUB_BASE_REF:-main}}
base=$(git merge-base "origin/$base" HEAD 2>/dev/null || git merge-base "$base" HEAD)

tmp=$(mktemp -d)
out=${FAIL_BEFORE_OUT:-$tmp/result.log}
cleanup() {
  git worktree remove --force "$tmp" >/dev/null 2>&1 || rm -rf "$tmp"
}
trap cleanup EXIT

git worktree add --detach --quiet "$tmp" "$base"

tests=()
while IFS= read -r file; do
  case $file in
    */src/test/* | */src/androidTest/*) tests+=("$file") ;;
  esac
done < <(git diff --name-only "$base"...HEAD)

if [ ${#tests[@]} -gt 0 ]; then
  if ! git diff "$base"...HEAD -- "${tests[@]}" | git -C "$tmp" apply --whitespace=nowarn; then
    echo "FAIL: the test changes do not apply to the base; fail-before cannot be proven." >&2
    exit 3
  fi
else
  echo "note: no test files changed; the acceptance command must still fail on the base." >&2
fi

set +e
(cd "$tmp" && bash -c "$command") >"$out" 2>&1
code=$?
set -e

tail -n 80 "$out" >&2 || true

if [ "$code" -eq 0 ]; then
  echo "FAIL: the acceptance command passes without the change; it does not exercise the fix." >&2
  exit 1
fi
case $code in
  126 | 127)
    echo "FAIL: the acceptance command could not run on the base (exit $code)." >&2
    exit 3
    ;;
esac
if grep -qE 'SDK location not found|Could not determine java version|not found: gradlew|command not found' "$out"; then
  echo "FAIL: the base run failed for environmental reasons, not because of the bug." >&2
  exit 3
fi
echo "Fail-before ok: the acceptance command fails on the base (exit $code)."

#!/usr/bin/env bash
# Deterministic review of an agent pull request.
#
# Arguments: [base-ref]
#
# The rubric is not taste: no existing test assertion was removed, and a new
# helper does not duplicate one that already exists.
#
# Prints a review body and exits 1 when it finds something.
set -euo pipefail

base=${1:-${GITHUB_BASE_REF:-main}}
base=$(git merge-base "origin/$base" HEAD 2>/dev/null || git merge-base "$base" HEAD)

findings=0
out=$(mktemp)
trap 'rm -f "$out"' EXIT

finding() {
  printf -- '- %s\n' "$*" >>"$out"
  findings=$((findings + 1))
}

printf '### Agent review\n\n' >"$out"

printf '**Tests**\n\n' >>"$out"
while IFS=$'\t' read -r status file; do
  case $file in
    */src/test/* | */src/androidTest/*) ;;
    *) continue ;;
  esac
  if [ "$status" = "D" ]; then
    finding "deleted test file: $file"
    continue
  fi
  removed=$(git diff -U0 "$base"...HEAD -- "$file" |
    grep -E '^-[^-]' |
    grep -E 'assert|Assert|verify\(|expect\(' || true)
  if [ -n "$removed" ]; then
    finding "removed assertions in $file"
    printf '```diff\n%s\n```\n' "$removed" >>"$out"
  fi
done < <(git diff --name-status "$base"...HEAD)
if [ "$findings" -eq 0 ]; then
  printf 'No existing assertion removed.\n\n' >>"$out"
fi

printf '**Duplicated helpers**\n\n' >>"$out"
added=$(mktemp)
git diff -U0 "$base"...HEAD -- '*.kt' | awk '
  /^\+\+\+ b\// { file = substr($0, 7) }
  /^\+[^+]/ {
    line = substr($0, 2)
    if (match(line, /fun [A-Za-z0-9_]+\(/)) {
      print file, substr(line, RSTART + 4, RLENGTH - 5)
    }
  }
' >"$added"
while read -r file name; do
  [ -n "${name:-}" ] || continue
  while IFS= read -r other; do
    other=${other#*:}
    [ "$other" = "$file" ] && continue
    finding "new function \`$name\` in $file already exists in $other"
  done < <(git grep -l -E "fun $name\(" "$base" -- '*.kt' 2>/dev/null || true)
done <"$added"
rm -f "$added"

if [ "$findings" -eq 0 ]; then
  printf 'No new function duplicates an existing one.\n\n' >>"$out"
  printf 'Review passed.\n' >>"$out"
else
  printf '\nReview found %s item(s). Address them or explain why they do not apply.\n' "$findings" >>"$out"
fi

cat "$out"
[ "$findings" -eq 0 ]

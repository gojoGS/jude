#!/usr/bin/env bash
# Enforce the issue's scope on the branch.
#
# Arguments: <scope-file> [base-ref]
# Environment: MAX_FILES (default 20), MAX_LINES (default 800)
#
# The scope file holds one path or directory prefix per line. A changed file is
# allowed when it equals an entry or sits under it. Enforcement files, workflow
# files and the gate budgets are denied whatever the issue says: an agent must
# not be able to relax the checks that judge it.
set -euo pipefail

scope_file=${1:?scope file required}
base=${2:-${GITHUB_BASE_REF:-main}}
base=$(git merge-base "origin/$base" HEAD 2>/dev/null || git merge-base "$base" HEAD)
max_files=${MAX_FILES:-20}
max_lines=${MAX_LINES:-800}

fail=0
note() {
  printf 'FAIL: %s\n' "$*" >&2
  fail=1
}

in_scope() {
  local file=$1 pattern
  while IFS= read -r pattern; do
    [ -z "$pattern" ] && continue
    pattern=${pattern%/}
    [[ $file == "$pattern" ]] && return 0
    [[ $file == "$pattern"/* ]] && return 0
  done <"$scope_file"
  return 1
}

changed=()
while IFS= read -r file; do
  [ -n "$file" ] && changed+=("$file")
done < <(git diff --name-only "$base"...HEAD)

[ ${#changed[@]} -gt 0 ] || {
  echo "FAIL: the branch changes no files." >&2
  exit 1
}

for file in "${changed[@]}"; do
  case $file in
    .github/workflows/* | .github/ISSUE_TEMPLATE/* | .github/CODEOWNERS | scripts/agent/* | scripts/check-gates.sh | scripts/check-patterns.sh)
      note "denied path: $file (enforcement files are not agent-editable)"
      continue
      ;;
  esac

  if [[ $file == scripts/*budget* ]]; then
    old=$(git show "$base:$file" 2>/dev/null || true)
    if [ -n "$old" ]; then
      old_file=$(mktemp)
      printf '%s\n' "$old" >"$old_file"
      if ! awk -v name="$file" '
        NR == FNR { if ($0 !~ /^[[:space:]]*#/ && NF >= 2) before[$1] = $2; next }
        $0 ~ /^[[:space:]]*#/ || NF < 2 { next }
        {
          if ($1 in before) {
            if ($2 + 0 > before[$1] + 0) {
              printf "FAIL: %s raised %s from %s to %s\n", name, $1, before[$1], $2
              bad = 1
            }
          } else if ($2 + 0 > 0) {
            printf "FAIL: %s adds %s at %s; new debt must start at 0\n", name, $1, $2
            bad = 1
          }
        }
        END { exit bad }
      ' "$old_file" "$file"; then
        fail=1
      fi
      rm -f "$old_file"
    fi
  fi

  if [[ $file == patterns/gates.yaml ]]; then
    before=$(git show "$base:$file" 2>/dev/null | grep -c 'active: true' || true)
    after=$(grep -c 'active: true' "$file" || true)
    if [ "${after:-0}" -lt "${before:-0}" ]; then
      note "patterns/gates.yaml disables a gate"
    fi
  fi

  in_scope "$file" || note "out of scope: $file"
done

lines=$(git diff --numstat "$base"...HEAD | awk '{ total += $1 + $2 } END { print total + 0 }')
if [ "${#changed[@]}" -gt "$max_files" ]; then
  note "${#changed[@]} files changed; the cap is $max_files"
fi
if [ "$lines" -gt "$max_lines" ]; then
  note "$lines lines changed; the cap is $max_lines"
fi

if [ "$fail" -ne 0 ]; then
  echo "Scope guard failed. Narrow the change to the issue's Scope paths or report blocked."
  exit 1
fi
echo "Scope ok: ${#changed[@]} files, $lines lines."

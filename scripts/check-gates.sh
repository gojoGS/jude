#!/usr/bin/env bash
# Gate integrity: fails when the analysis gates are weakened, bypassed, or quietly outgrown.
#
# The budgets are the debt, not the goal. They may only shrink: a new per-file entry must start at
# 0 and an existing one may not rise. A new pattern key is seeded at what the sources measure that
# day, then ratchets like the rest; the script's key list is itself owned by the gate owner.
#
# Usage: bash scripts/check-gates.sh           # check
#        bash scripts/check-gates.sh --update  # rewrite the generated budgets
set -euo pipefail
cd "$(dirname "$0")/.."

sources="app/src/main backend/src/main contracts/src/main"
file_limit=600
fail=0

suppression_budget=scripts/suppression-budget.txt
ignore_budget=scripts/pattern-ignore-budget.txt
size_budget=scripts/file-size-budget.txt
lint_budget=scripts/lint-budget.txt
lint_report=app/build/reports/lint-results-debug.xml

# ---------------------------------------------------------------- generators

generate_suppressions() {
  # Counts every annotation form, including a multi-line @Suppress( ... ).
  { grep -rnE '@Suppress(Lint)?\(' $sources || true; } \
    | cut -d: -f1 | sort | uniq -c | awk '{print $2, $1}' | sort
}

generate_ignores() {
  { grep -rn 'patterns:ignore' $sources || true; } \
    | cut -d: -f1 | sort | uniq -c | awk '{print $2, $1}' | sort
}

generate_sizes() {
  find $sources -type f -name '*.kt' | while IFS= read -r f; do
    lines=$(wc -l < "$f" | tr -d ' ')
    if [ "$lines" -ge "$file_limit" ]; then
      echo "$f $lines"
    fi
  done | sort
}

generate_lint() {
  if [ ! -f "$lint_report" ]; then
    echo "FAIL: $lint_report is missing; run :app:lintDebug before this check." >&2
    exit 2
  fi
  echo "errors $(grep -c 'severity="Error"' "$lint_report" || true)"
  echo "warnings $(grep -c 'severity="Warning"' "$lint_report" || true)"
}

# ---------------------------------------------------------------- comparison

check_budget() {
  local name="$1" current="$2" budget_file="$3"
  if [ ! -f "$budget_file" ]; then
    echo "FAIL: $budget_file is missing. Run: bash scripts/check-gates.sh --update"
    fail=1
    return
  fi
  local tmp
  tmp=$(mktemp)
  printf '%s\n' "$current" > "$tmp"
  while read -r key value; do
    case "${key:-}" in ''|\#*) continue ;; esac
    local allowed
    allowed=$(awk -v k="$key" '$1==k {print $2; exit}' "$budget_file")
    if [ -z "${allowed:-}" ]; then
      if [ "$value" -gt 0 ]; then
        echo "FAIL: $name new entry '$key' is $value; new debt must start at 0."
        fail=1
      fi
    elif [ "$value" -gt "$allowed" ]; then
      echo "FAIL: $name '$key' grew from $allowed to $value."
      fail=1
    elif [ "$value" -lt "$allowed" ]; then
      echo "note: $name '$key' is $value, budget $allowed. Lower the budget in this PR."
    fi
  done < "$tmp"
  rm -f "$tmp"
}

# ---------------------------------------------------------------- gate config

yaml_number() {
  awk -v key="$1" '
    $0 ~ "^[[:space:]]*" key ":" {
      if ($0 ~ /[0-9]/) { line = $0 } else { getline line }
      sub(/^[^0-9]*/, "", line)
      sub(/[^0-9].*/, "", line)
      print line
      exit
    }
  ' config/detekt/detekt.yml
}

check_max() {
  local label="$1" actual="$2" allowed="$3"
  if [ -z "$actual" ]; then
    echo "FAIL: detekt config is missing the $label limit; its default is looser."
    fail=1
  elif [ "$actual" -gt "$allowed" ]; then
    echo "FAIL: detekt $label is $actual, above the agreed maximum of $allowed."
    fail=1
  fi
}

check_gate_config() {
  # Detekt 2 removed `maxIssues`; the equivalent is to fail on every severity. This must stay
  # on in every module, otherwise a warning-level finding no longer fails the build.
  for module in app backend contracts; do
    if ! grep -q 'failOnSeverity = dev.detekt.gradle.extensions.FailOnSeverity.Info' \
      "$module/build.gradle.kts"; then
      echo "FAIL: $module detekt must fail on Info findings; the build gate is looser."
      fail=1
    fi
  done
  # The naming hole: without this, `catch (expected: Exception)` passes without a suppression.
  local strict_names
  strict_names=$(grep -c "allowedExceptionNameRegex: '_'" config/detekt/detekt.yml || true)
  if [ "${strict_names:-0}" -lt 2 ]; then
    echo "FAIL: TooGenericExceptionCaught and SwallowedException must both require a real name."
    fail=1
  fi
  check_max LongMethod.allowedLines "$(yaml_number LongMethod)" 120
  check_max CyclomaticComplexMethod.allowedComplexity "$(yaml_number CyclomaticComplexMethod)" 20
  check_max LargeClass.allowedLines "$(yaml_number LargeClass)" 800
  check_max LongParameterList.allowedFunctionParameters "$(yaml_number allowedFunctionParameters)" 8
  check_max LongParameterList.allowedConstructorParameters "$(yaml_number allowedConstructorParameters)" 10
  check_max ReturnCount.max "$(yaml_number ReturnCount)" 8

  if grep -qE 'allowFindings = true' app/build.gradle.kts; then
    echo "FAIL: the AST pattern gate reports findings instead of failing."
    fail=1
  fi
  if ! grep -q ':app:patternsCheck' build.gradle.kts; then
    echo "FAIL: verify does not run :app:patternsCheck."
    fail=1
  fi

  # A baseline file is a hidden budget: findings disappear without being fixed.
  local baselines
  baselines=$(git ls-files | grep -Ei '(^|/)(detekt|lint|checkstyle)[^/]*baseline[^/]*\.(xml|json)$' || true)
  if [ -n "$baselines" ]; then
    echo "FAIL: analysis baselines are not allowed:"
    echo "$baselines"
    fail=1
  fi
}

# ---------------------------------------------------------------- budget ratchet

check_budget_diff() {
  local f="$1" current="$2"
  [ -f "$f" ] || return 0
  local base="${GITHUB_BASE_REF:-main}"
  local ref="origin/$base"
  if ! git rev-parse --verify --quiet "$ref" >/dev/null; then
    echo "note: no $ref to compare; skipping the budget ratchet for $f"
    return 0
  fi
  local old
  if ! old=$(git show "$ref:$f" 2>/dev/null); then
    echo "note: $f is new on this branch; nothing to compare."
    return 0
  fi
  local tmp_old tmp_current
  tmp_old=$(mktemp)
  tmp_current=$(mktemp)
  printf '%s\n' "$old" > "$tmp_old"
  printf '%s\n' "$current" > "$tmp_current"
  while read -r key value; do
    case "${key:-}" in ''|\#*) continue ;; esac
    local before
    before=$(awk -v k="$key" '$1==k {print $2; exit}' "$tmp_old")
    if [ -z "${before:-}" ]; then
      local measured
      measured=$(awk -v k="$key" '$1==k {print $2; exit}' "$tmp_current")
      if [ "${measured:-0}" != "$value" ]; then
        echo "FAIL: $f adds '$key' at $value but the sources measure ${measured:-0}."
        fail=1
      fi
    elif [ "$value" -gt "$before" ]; then
      echo "FAIL: $f raised '$key' from $before to $value. Budgets only go down."
      fail=1
    fi
  done < "$f"
  rm -f "$tmp_old" "$tmp_current"
}

# ---------------------------------------------------------------- update

if [ "${1:-}" = "--update" ]; then
  {
    echo "# @Suppress/@SuppressLint per main-source file. The count only goes down;"
    echo "# adding one means editing this file, which the gate owner reviews."
    generate_suppressions
  } > "$suppression_budget"
  {
    echo "# // patterns:ignore directives per main-source file. The count only goes down."
    generate_ignores
  } > "$ignore_budget"
  {
    echo "# Main sources at or above $file_limit lines. The count only goes down;"
    echo "# a new file this size must be split instead of budgeted."
    generate_sizes
  } > "$size_budget"
  {
    echo "# Android lint severities for :app. The count only goes down."
    generate_lint
  } > "$lint_budget"
  for f in "$suppression_budget" "$ignore_budget" "$size_budget" "$lint_budget"; do
    echo "== $f"
    cat "$f"
  done
  exit 0
fi

# ---------------------------------------------------------------- run

check_gate_config
suppressions=$(generate_suppressions)
ignores=$(generate_ignores)
sizes=$(generate_sizes)
lint=$(generate_lint)
check_budget "suppressions" "$suppressions" "$suppression_budget"
check_budget "pattern ignores" "$ignores" "$ignore_budget"
check_budget "file size" "$sizes" "$size_budget"
check_budget "lint" "$lint" "$lint_budget"
check_budget_diff scripts/pattern-budget.txt "$(bash scripts/check-patterns.sh --print 2>/dev/null || true)"
check_budget_diff "$suppression_budget" "$suppressions"
check_budget_diff "$ignore_budget" "$ignores"
check_budget_diff "$size_budget" "$sizes"
check_budget_diff "$lint_budget" "$lint"

if [ "$fail" -ne 0 ]; then
  echo "Gate integrity failed. Fix the findings; do not raise a budget or suppress the rule."
  exit 1
fi
echo "Gate integrity ok."

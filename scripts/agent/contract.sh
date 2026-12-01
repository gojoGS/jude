#!/usr/bin/env bash
# Read the machine-readable contract out of an agent issue.
#
# The issue forms render each field under a fixed heading. Those headings are the
# contract; prose elsewhere in the body is not parsed and is not trusted.
#
# Usage:
#   contract.sh acceptance <body-file>
#   contract.sh scope <body-file>
#   contract.sh check <body-file>
set -euo pipefail

section() {
  awk -v want="### $1" '
    { sub(/\r$/, "") }
    $0 == want { on = 1; next }
    on && /^### / { exit }
    on { print }
  ' "$2"
}

acceptance() {
  local value
  value=$(section "Acceptance command" "$1" | sed '/^[[:space:]]*$/d' | head -n 1)
  value=$(printf '%s' "$value" |
    sed -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//' -e 's/^`\{1,\}//' -e 's/`\{1,\}$//')
  printf '%s\n' "$value"
}

scope() {
  section "Scope paths" "$1" |
    sed -e 's/#.*//' -e 's/^[[:space:]]*//' -e 's/[[:space:]]*$//' |
    sed '/^$/d'
}

valid_command() {
  [[ $1 =~ ^(bash|sh|gradle|\./gradlew|java|python3?|node|npm|pnpm|yarn|pytest|go|cargo|dotnet|mvn)([[:space:]].*)?$ ]]
}

validate() {
  local body=$1 command scope_text line
  command=$(acceptance "$body")
  [ -n "$command" ] || {
    echo "FAIL: the issue has no '### Acceptance command' section." >&2
    return 2
  }
  valid_command "$command" || {
    echo "FAIL: the acceptance value is not a runnable command: $command" >&2
    return 2
  }
  scope_text=$(scope "$body")
  [ -n "$scope_text" ] || {
    echo "FAIL: the issue has no '### Scope paths' section." >&2
    return 2
  }
  while IFS= read -r line; do
    case $line in
      /* | *..* | *\\*)
        echo "FAIL: scope entry must be a relative path: $line" >&2
        return 2
        ;;
    esac
  done <<<"$scope_text"
  printf 'acceptance=%s\n' "$command"
  while IFS= read -r line; do printf 'scope=%s\n' "$line"; done <<<"$scope_text"
}

case ${1:-} in
  acceptance)
    value=$(acceptance "${2:?body file required}")
    [ -n "$value" ] || {
      echo "FAIL: the issue has no '### Acceptance command' section." >&2
      exit 2
    }
    printf '%s\n' "$value"
    ;;
  scope)
    value=$(scope "${2:?body file required}")
    [ -n "$value" ] || {
      echo "FAIL: the issue has no '### Scope paths' section." >&2
      exit 2
    }
    printf '%s\n' "$value"
    ;;
  check) validate "${2:?body file required}" ;;
  *)
    sed -n '2,10p' "$0" >&2
    exit 1
    ;;
esac

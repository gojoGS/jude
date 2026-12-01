#!/usr/bin/env bash
# Applies the main-branch ruleset: the `build` check must pass on an up-to-date branch, a PR needs
# one code-owner approval, history stays linear, and nobody (admins included) can force-push or
# delete. Idempotent: re-running updates the existing ruleset.
#
# GitHub only offers branch protection and repository rulesets for private repositories on a paid
# plan. On the free plan the API answers 403; this script reports that instead of pretending main
# is protected. Making the repository public also enables it.
set -euo pipefail
cd "$(dirname "$0")/.."

repo="${1:-$(gh repo view --json nameWithOwner -q .nameWithOwner)}"
payload=$(mktemp)
trap 'rm -f "$payload"' EXIT

cat > "$payload" <<'JSON'
{
  "name": "main protection",
  "target": "branch",
  "enforcement": "active",
  "conditions": {
    "ref_name": {
      "include": ["refs/heads/main"],
      "exclude": []
    }
  },
  "rules": [
    { "type": "deletion" },
    { "type": "non_fast_forward" },
    { "type": "required_linear_history" },
    {
      "type": "required_status_checks",
      "parameters": {
        "strict_required_status_checks_policy": true,
        "required_status_checks": [
        { "context": "build" },
        { "context": "contract" }
      ]
      }
    },
    {
      "type": "pull_request",
      "parameters": {
        "required_approving_review_count": 1,
        "dismiss_stale_reviews_on_push": true,
        "require_code_owner_review": true,
        "require_last_push_approval": false,
        "required_review_thread_resolution": true
      }
    }
  ],
  "bypass_actors": []
}
JSON

existing=$(gh api "repos/$repo/rulesets" --jq '.[] | select(.name == "main protection") | .id' 2>/dev/null || true)
if ! output=$(
  if [ -n "$existing" ]; then
    gh api -X PUT "repos/$repo/rulesets/$existing" --input "$payload" 2>&1
  else
    gh api -X POST "repos/$repo/rulesets" --input "$payload" 2>&1
  fi
); then
  printf '%s\n' "$output" >&2
  echo "No ruleset applied: main is still pushable." >&2
  echo "Enable GitHub Pro (or make the repository public), then run this script again." >&2
  exit 1
fi
printf '%s\n' "$output"

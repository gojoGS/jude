#!/usr/bin/env bash
# Compose the pull request body from workflow output.
#
# Arguments: <issue> <acceptance> <baseline-log> <result-log> <files> <summary>
#
# Only the summary is agent text. The acceptance output, the diff stat and the
# file list are written by the workflow from the run itself, so the PR cannot
# claim verification that did not happen.
set -euo pipefail

issue=${1:?issue number required}
acceptance=${2:?acceptance command required}
baseline=${3:?baseline log required}
result=${4:?result log required}
files=${5:?file list required}
summary=${6:-/dev/null}

block() {
  local file=$1
  if [ -s "$file" ]; then
    tail -n 100 "$file"
  else
    echo "(no output)"
  fi
}

cat <<EOF
<!-- agent-contract issue=$issue -->
## Summary

$(if [ -s "$summary" ]; then cat "$summary"; else echo "No summary supplied."; fi)

Fixes #$issue.

## Acceptance

\`$acceptance\`

On main:

\`\`\`text
$(block "$baseline")
\`\`\`

On this branch:

\`\`\`text
$(block "$result")
\`\`\`

## Diff

\`\`\`text
$(cat "$files")
\`\`\`
EOF

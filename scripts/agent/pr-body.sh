#!/usr/bin/env bash
# Compose the pull request body from workflow output.
#
# Arguments: <issue> <files> <summary>
#
# Only the summary is agent text. The diff stat is written by the workflow from
# the run itself, so the PR cannot claim work that did not happen.
set -euo pipefail

issue=${1:?issue number required}
files=${2:?file list required}
summary=${3:-/dev/null}

cat <<EOF
## Summary

$(if [ -s "$summary" ]; then cat "$summary"; else echo "No summary supplied."; fi)

Fixes #$issue.

## Diff

\`\`\`text
$(cat "$files")
\`\`\`
EOF

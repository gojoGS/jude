#!/usr/bin/env bash
# Pattern ratchet: fails when a known anti-pattern grows.
# Budgets live in scripts/pattern-budget.txt, one "name count" pair per line.
set -euo pipefail
cd "$(dirname "$0")/.."

budget_file="scripts/pattern-budget.txt"
app="app/src/main/java"
all_main="$app backend/src/main contracts/src/main"

compute() {
  case "$1" in
    theme_switch_outside_skin)
      { grep -rn "when (theme)" $app \
        | grep -v "JudeSkin.kt" | grep -v "JudeTheme.kt" | grep -v "JudeThemeScope.kt" || true; } | wc -l ;;
    # theme_store_reads is owned by the AST rule, which names the four holders instead of
    # counting every read; the text version was a stale duplicate.
    buildconfig_backend_reads)
      # BackendConfig is the one place that may read the compiled-in defaults.
      { grep -rn "BuildConfig.BACKEND_" $all_main \
        | grep -v 'backend/BackendConfig.kt' || true; } | wc -l ;;
    non_test_bangbang)
      { grep -rn '!!' $all_main | grep -v 'Test.kt' || true; } | wc -l ;;
    deviceactions_catch)
      { for f in \
          "devices/DeviceActions" \
          "actions/AppLabel" "actions/SystemActions" "actions/MediaActions" \
          "actions/NotificationActions" "actions/SpotifyActions" "actions/ContactActions" \
          "actions/AppActions" "actions/ConfirmationActions" \
          "reminders/ReminderActions"; do
          cat "$app/dev/jude/assistant/$f.kt"
        done | grep -c "catch (" || true; } ;;
    deviceactions_loc)
      { wc -l < "$app/dev/jude/assistant/devices/DeviceActions.kt" || true; } ;;
    dp_literals)
      { grep -rnE "dp\([0-9]" $app || true; } | wc -l ;;
    hardcoded_ui_assignments)
      { grep -rnE '\.text = "|setText\("|Toast\.makeText\([^,]+, *"' $app || true; } | wc -l ;;
    store_sync_references)
      # The repository interface may name the sync layer in KDoc, never call it.
      { grep -nE "ConversationSync" "$app/dev/jude/assistant/data/ConversationRepository.kt" \
        | grep -vE '^[0-9]+:\s*(//|\*|/\*)' || true; } | wc -l ;;
    broad_catches)
      { grep -rnE 'catch \([A-Za-z_][A-Za-z0-9_]*: *(Exception|Throwable|RuntimeException)\)' \
        $all_main || true; } | wc -l ;;
    tool_json_reads)
      { grep -nE "optString\(|optInt\(|optLong\(|optBoolean\(|has\(|optJSONObject\(" \
        "$app/dev/jude/assistant/devices/DeviceActions.kt" \
        "$app/dev/jude/assistant/actions/ActionEvents.kt" \
        "$app/dev/jude/assistant/devices/DeviceActionClient.kt" || true; } | wc -l ;;
    deviceactions_confirmation_literals)
      { awk '/val confirmation = ToolPayloads.args\("request_confirmation"/,/if \(message.isEmpty\(\) && fields.isEmpty\(\)\)/' \
        "$app/dev/jude/assistant/actions/ConfirmationActions.kt" | grep -oE '\b(80|24|300|200|160|8)\b' || true; } | wc -l ;;
    listener_blocking_waits)
      { grep -rnE "awaitNanos|Thread\.sleep" \
        "$app/dev/jude/assistant/platform/JudeNotificationListener.kt" \
        "$app/dev/jude/assistant/voice/ListenerConnection.kt" \
        "$app/dev/jude/assistant/devices/DeviceActions.kt" \
        "$app/dev/jude/assistant/devices/DeviceActionClient.kt" || true; } | wc -l ;;
    *)
      echo "unknown pattern: $1" >&2; exit 2 ;;
  esac
}

keys="theme_switch_outside_skin buildconfig_backend_reads non_test_bangbang deviceactions_catch deviceactions_loc dp_literals hardcoded_ui_assignments store_sync_references tool_json_reads deviceactions_confirmation_literals listener_blocking_waits broad_catches"

if [ "${1:-}" = "--print" ]; then
  for key in $keys; do
    echo "$key $(compute "$key" | tr -d '\r\n ')"
  done
  exit 0
fi

if [ "${1:-}" = "--update" ]; then
  : > "$budget_file"
  for key in $keys; do
    echo "$key $(compute "$key" | tr -d '\r\n ')" >> "$budget_file"
  done
  cat "$budget_file"
  exit 0
fi

# A key missing from the budget file would otherwise be silently unmeasured, so removing a line
# must not be a way to retire a check. Retire one by removing it from `keys` above.
missing=""
for key in $keys; do
  awk -v k="$key" '$1==k {found=1} END {exit !found}' "$budget_file" || missing="$missing $key"
done
if [ -n "$missing" ]; then
  echo "FAIL: pattern-budget.txt is missing:$missing. Every key must stay listed."
  exit 2
fi

fail=0
printf '%-32s %8s %8s\n' "pattern" "count" "budget"
while read -r key budget; do
  case "${key:-}" in ""|\#*) continue ;; esac
  current=$(compute "$key" | tr -d '\r\n ')
  current=${current:-0}
  case "$current" in
    ''|*[!0-9]*)
      echo "FAIL: $key produced a non-numeric count ($current). Fix the pattern command."
      exit 2 ;;
  esac
  printf '%-32s %8s %8s\n' "$key" "$current" "$budget"
  if [ "$current" -gt "$budget" ]; then
    echo "FAIL: $key grew from $budget to $current. Fix the new occurrence, or justify and raise the budget in the same PR."
    fail=1
  elif [ "$current" -lt "$budget" ]; then
    echo "note: $key is $current, budget $budget. Lower the budget in this PR."
  fi
done < "$budget_file"

exit "$fail"

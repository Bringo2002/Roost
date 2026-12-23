#!/usr/bin/env bash
# Tests for check-commit-trailers.sh.
#
# Builds a throwaway repository, makes one commit per case and checks whether
# the script accepts or rejects it. Run: bash .github/scripts/test-check-commit-trailers.sh
set -euo pipefail

script="$(cd "$(dirname "$0")" && pwd)/check-commit-trailers.sh"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

cd "$work"
git init -q .
git config user.name "Hygiene Test"
git config user.email "hygiene-test@example.invalid"
git config commit.gpgsign false
git commit -q --allow-empty -m "base"
base="$(git rev-parse HEAD)"

failures=0

# check <expected exit code> <description> <commit message>
check() {
  local expected="$1" label="$2" message="$3" actual
  git reset -q --hard "$base"
  git commit -q --allow-empty -m "$message"
  set +e
  bash "$script" "$base" "$(git rev-parse HEAD)" >/dev/null 2>&1
  actual=$?
  set -e
  if [ "$actual" -eq "$expected" ]; then
    echo "ok   - $label"
  else
    echo "FAIL - $label (expected exit $expected, got $actual)"
    failures=$((failures + 1))
  fi
}

check 0 "plain commit is accepted" \
  "feat: add a thing"
check 0 "human co-author is accepted" \
  $'feat: add a thing\n\nCo-authored-by: Jane Doe <jane@example.com>'
check 1 "Claude co-author is rejected" \
  $'feat: add a thing\n\nCo-Authored-By: Claude <noreply@anthropic.com>'
check 1 "Claude-Session link is rejected" \
  $'feat: add a thing\n\nClaude-Session: https://claude.ai/code/session_abc'
check 1 "Copilot co-author is rejected" \
  $'feat: add a thing\n\nCo-authored-by: Copilot <copilot@github.com>'
check 1 "Gemini co-author is rejected" \
  $'feat: add a thing\n\nCo-authored-by: Gemini <gemini@example.com>'
check 1 "Grok Build co-author is rejected" \
  $'feat: add a thing\n\nCo-authored-by: Grok Build <cursoragent@cursor.com>'
check 1 "Cursor agent co-author is rejected" \
  $'feat: add a thing\n\nCo-authored-by: Cursor Agent <cursoragent@cursor.com>'
check 1 "cursor.com address on any line is rejected" \
  $'feat: add a thing\n\nSee https://cursor.com/agents/abc'
check 1 "Generated-By tag is rejected" \
  $'feat: add a thing\n\nGenerated-By: some tool'
check 1 "AI-Assisted tag is rejected" \
  $'feat: add a thing\n\nAI-Assisted: yes'

if [ "$failures" -ne 0 ]; then
  echo "$failures case(s) failed."
  exit 1
fi
echo "All cases passed."

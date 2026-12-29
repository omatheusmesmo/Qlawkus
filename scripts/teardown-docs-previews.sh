#!/usr/bin/env bash
# Take down the docs previews on Surge.sh whose pull request is no longer open.
# Usage: SURGE_TOKEN=... GH_TOKEN=... GH_REPO=owner/repo scripts/teardown-docs-previews.sh
# It compares what is published with the state of each pull request, so a preview that one run misses
# is taken down by the next one. A preview whose pull request cannot be read stays, and fails the run.
set -uo pipefail

marker='<!-- docs-preview-marker -->'
expired="🙈 The PR is closed and the docs preview is expired.
$marker"
: "${SURGE_TOKEN:?}" "${GH_REPO:?}"

if ! published="$(surge list --all --token "$SURGE_TOKEN" < /dev/null)"; then
  echo "could not list the published sites" >&2
  exit 1
fi

failures=0
while read -r id; do
  [ -n "$id" ] || continue
  domain="qlawkus-docs-$id-preview.surge.sh"
  if ! state="$(gh pr view "$id" --json state --jq .state)"; then
    echo "$domain: could not read pull request $id" >&2
    failures=$((failures + 1))
    continue
  fi
  if [ "$state" = OPEN ]; then
    echo "$domain: kept, pull request $id is open"
    continue
  fi
  if ! answer="$(surge teardown "$domain" --token "$SURGE_TOKEN" < /dev/null)"; then
    echo "$domain: teardown failed: $answer" >&2
    failures=$((failures + 1))
    continue
  fi
  echo "$domain: taken down"
  comment="$(gh api --paginate "repos/$GH_REPO/issues/$id/comments" \
    --jq ".[] | select(.user.login == \"github-actions[bot]\" and (.body | contains(\"$marker\"))) | .id" | head -n 1)"
  if [ -n "$comment" ]; then
    gh api --method PATCH "repos/$GH_REPO/issues/comments/$comment" -f body="$expired" --silent \
      || echo "$domain: could not update the comment" >&2
  fi
done < <(sed 's/\x1b\[[0-9;]*m//g' <<< "$published" | grep -oE '(^|[^[:alnum:]-])qlawkus-docs-[0-9]+-preview\.surge\.sh' | grep -oE '[0-9]+' | sort -un)

[ "$failures" -eq 0 ] || { echo "$failures previews need a look" >&2; exit 1; }

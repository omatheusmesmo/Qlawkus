#!/usr/bin/env bash
# Filter a candidate module list down to the modules the pull request impacts.
# Usage: filter-modules.sh <impacted-file> <base-prefix> <candidates-json-array>
# Prints a compact JSON array of the impacted candidates, in input order. The impacted file holds
# root-relative module paths, one per line, or the single word ALL. Adapted from the script of the
# same name in quarkiverse/quarkus-langchain4j (Apache-2.0), which took it from the Quarkus build.
set -uo pipefail

impacted_file="$1"
base_prefix="$2"
candidates="$3"

if [ "$(cat "$impacted_file")" = "ALL" ]; then
  jq -c '.' <<<"$candidates"
  exit 0
fi

impacted_json="$(sed '/^$/d' "$impacted_file" | jq -R -s -c 'split("\n") | map(select(length > 0))')"

jq -c --arg base "$base_prefix" --argjson impacted "$impacted_json" '
  map(
    . as $c
    | (if $base == "" then $c else $base + "/" + $c end) as $x
    | select(any($impacted[]; . == $x or startswith($x + "/")))
  )
' <<<"$candidates"

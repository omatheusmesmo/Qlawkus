#!/usr/bin/env bash
# Compares measurements from scripts/measure-native.sh with a committed baseline and fails when a
# measure is past its margin.
#
# Usage: scripts/check-footprint.sh <baseline.json> <measurement.json>...
#
# Prints a Markdown table on stdout and one line per failure on stderr. Exit 0: every baseline
# measure is within its margin. Exit 1: a measure is past its margin, or was not measured. Exit 2:
# the arguments or a file cannot be used. A measure or distribution the baseline does not hold is
# listed as "no baseline" and never fails.
#
# The start time compared is the median of the iterations, not their average: the first start of a
# binary reads it from a cold disk, and one such run moves an average of three by half.
set -euo pipefail

refuse() {
  echo "$1" >&2
  exit 2
}

if [ "$#" -lt 2 ]; then
  refuse "Usage: scripts/check-footprint.sh <baseline.json> <measurement.json>..."
fi
baseline="$1"
shift

for file in "$baseline" "$@"; do
  [ -f "$file" ] || refuse "no such file: $file"
  jq -es 'length == 1 and (.[0] | type == "object")' "$file" > /dev/null 2>&1 || refuse "not valid JSON: $file"
done

malformed="$(jq -r '
  def positive: type == "number" and . > 0;
  [.distributions | to_entries[] | .key as $label | .value | to_entries[]
    | select((.value.value | positive | not) or (.value.margin_percent | positive | not))
    | "\($label).\(.key)"] | join(", ")' "$baseline")" || refuse "no distributions object in $baseline"
[ -z "$malformed" ] || refuse "each baseline measure needs a positive value and margin_percent: $malformed"

repeated="$(jq -rs 'group_by(.label) | map(select(length > 1) | .[0].label) | join(", ")' "$@")"
[ -z "$repeated" ] || refuse "measured twice: $repeated"

report="$(jq -s --slurpfile baseline "$baseline" '
  def round1: . * 10 | round / 10;
  def median: sort | length as $n
    | if $n == 0 then null
      elif $n % 2 == 1 then .[($n - 1) / 2]
      else (.[$n / 2 - 1] + .[$n / 2]) / 2 end;
  def names: {
    size_bytes: "Binary size",
    ttfr_median_ms: "Time to first request, median",
    rss_startup_avg_mib: "RSS at startup",
    rss_first_request_avg_mib: "RSS after first request",
    idle_cpu_ms: "Idle CPU per minute",
    idle_threads: "Threads while idle"
  };
  def shown($measure):
    if . == null then "none"
    elif $measure == "size_bytes" then "\(. / 1048576 | round1) MiB"
    elif $measure | endswith("_ms") then "\(round1) ms"
    elif $measure | endswith("_mib") then "\(round1) MiB"
    else tostring end;

  (map({key: .label, value: (. + {ttfr_median_ms: (.ttfr_ms // [] | median)})}) | from_entries) as $measured
  | $baseline[0].distributions as $wanted
  | [ ($wanted + $measured | keys[]) as $label
    | (names + ($wanted[$label] // {}) | keys_unsorted[]) as $measure
    | $wanted[$label][$measure] as $base
    | $measured[$label][$measure] as $value
    | select($base != null or $value != null)
    | {
        label: $label,
        name: (names[$measure] // $measure),
        base: ($base.value | shown($measure)),
        value: ($value | shown($measure)),
        margin: $base.margin_percent
      }
    | if $base == null then . + {verdict: "no baseline"}
      elif $value == null then . + {
        verdict: "not measured",
        failure: "\(.label): \(.name) was not measured, baseline \(.base)"
      }
      else (($value / $base.value - 1) * 100 | round1) as $change
        | . + {change: "\(if $change > 0 then "+" else "" end)\($change)%"}
        | if $value > $base.value * (1 + .margin / 100) then . + {
            verdict: "**past the margin**",
            failure: "\(.label): \(.name) is \(.value), baseline \(.base), \(.change) is past the \(.margin)% margin"
          }
          elif $value < $base.value * (1 - .margin / 100) then . + {verdict: "ok, lower the baseline"}
          else . + {verdict: "ok"} end
      end
    ]' "$@")"

jq -r '
  "| Distribution | Measure | Baseline | Measured | Change | Margin | Result |",
  "|---|---|---|---|---|---|---|",
  (.[] | "| \(.label) | \(.name) | \(.base) | \(.value) | \(.change // "n/a") | \(if .margin then "\(.margin)%" else "n/a" end) | \(.verdict) |")
' <<< "$report"

prefix=""
if [ "${GITHUB_ACTIONS:-}" = true ]; then
  prefix="::error title=Footprint regression::"
fi
jq -r --arg prefix "$prefix" '.[] | select(.failure) | $prefix + .failure' <<< "$report" >&2
failed="$(jq '[.[] | select(.failure)] | length' <<< "$report")"
if [ "$failed" -gt 0 ]; then
  echo "$failed measure(s) failed. If the change is meant, update $baseline in a reviewed commit that says why." >&2
  exit 1
fi

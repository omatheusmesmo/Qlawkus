#!/usr/bin/env bash
# Checks the licenses of a CycloneDX SBOM against .license-allowlist.txt: every component with a
# license must carry only allowed license names, and every library (a component with a purl)
# must carry at least one; the files of the distribution itself (no purl) are not libraries.
# Prints each offending component and fails when there is one.
# Usage: scripts/check-licenses.sh <sbom.json> [allowlist]
set -euo pipefail

sbom="${1:?usage: check-licenses.sh <sbom.json> [allowlist]}"
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
allowlist="${2:-${repo_root}/.license-allowlist.txt}"

allowed="$(grep -v '^[[:space:]]*#' "${allowlist}" | grep -v '^[[:space:]]*$' | cut -d'|' -f1 | jq -R . | jq -s .)"

offenders="$(jq -r --argjson allowed "${allowed}" '
  .components[]
  | select(.purl != null)
  | (.licenses // [] | map(.license.id // .license.name // .expression)) as $names
  | (.group // "") + ":" + .name + ":" + (.version // "") as $id
  | if ($names | length) == 0 then "\($id): no license"
    else ($names | map(select(. as $n | $allowed | index($n) | not))) as $bad
         | if ($bad | length) > 0 then "\($id): \($bad | join(", "))" else empty end
    end
' "${sbom}")"

total="$(jq '[.components[] | select(.purl != null)] | length' "${sbom}")"
if [ -n "${offenders}" ]; then
  echo "${offenders}" >&2
  echo "FAIL: $(echo "${offenders}" | wc -l) of ${total} libraries have a license outside ${allowlist##*/}; allow it there with the reason, or replace the library" >&2
  exit 1
fi
echo "ok:   the ${total} libraries of ${sbom##*/} carry only allowed licenses"

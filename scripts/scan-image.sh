#!/usr/bin/env bash
# Scans a local image with Trivy: writes its CycloneDX SBOM and a JSON vulnerability report to a directory,
# prints the findings of severity HIGH and CRITICAL that have a fix, and fails on the ones of severity
# CRITICAL. Findings listed in .trivyignore.yaml (each with a reason and an expiry date) are left out.
# Usage: scripts/scan-image.sh <image> [output-directory]
# Tuning, all optional: SCAN_FAIL_SEVERITY (comma separated, CRITICAL), SCAN_TRIVY_IMAGE (the pinned
# scanner image), SCAN_CACHE (the vulnerability database cache, ~/.cache/trivy).
set -euo pipefail

image="${1:?usage: scan-image.sh <image> [output-directory]}"
out="${2:-scan-report}"
fail_on="${SCAN_FAIL_SEVERITY:-CRITICAL}"
trivy_image="${SCAN_TRIVY_IMAGE:-ghcr.io/aquasecurity/trivy:0.77.0}"
cache="${SCAN_CACHE:-${HOME}/.cache/trivy}"
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

mkdir -p "${out}" "${cache}"
out="$(cd "${out}" && pwd)"

trivy() {
  docker run --rm \
    -v /var/run/docker.sock:/var/run/docker.sock \
    -v "${cache}:/root/.cache" \
    -v "${out}:/out" \
    -v "${repo_root}/.trivyignore.yaml:/.trivyignore.yaml:ro" \
    "${trivy_image}" "$@"
}

trivy image --quiet --scanners vuln --list-all-pkgs --ignore-unfixed --ignorefile /.trivyignore.yaml \
  --format json --output /out/vulnerabilities.json "${image}"
trivy convert --quiet --format cyclonedx --output /out/image.cdx.json /out/vulnerabilities.json
echo "SBOM: ${out}/image.cdx.json ($(grep -c '"bom-ref"' "${out}/image.cdx.json") components)"
trivy convert --format table --severity HIGH,CRITICAL --ignorefile /.trivyignore.yaml /out/vulnerabilities.json

status=0
trivy convert --quiet --format table --severity "${fail_on}" --exit-code 1 \
  --ignorefile /.trivyignore.yaml /out/vulnerabilities.json > /dev/null || status=$?
docker run --rm -v "${out}:/out" --entrypoint chown "${trivy_image}" -R "$(id -u):$(id -g)" /out || true
if [ "${status}" -ne 0 ]; then
  echo "FAIL: ${image} has a fixable vulnerability of severity ${fail_on}; fix it or add it to .trivyignore.yaml with a reason and an expiry date" >&2
  exit 1
fi
echo "ok:   no fixable ${fail_on} vulnerability in ${image}"

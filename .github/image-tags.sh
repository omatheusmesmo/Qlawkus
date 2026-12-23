#!/usr/bin/env bash
# Decide what an image run publishes, as `key=value` lines for GITHUB_OUTPUT.
# Usage: image-tags.sh <version> <push> <release>
# The arguments are the inputs of publish-images.yml. A push to main has no inputs, and that is how it
# is told apart: a called workflow sees the event of its caller, so a release started by a tag push
# also reports `push`. Only the caller that passes release=true moves the `latest` tags.
set -euo pipefail

version="${1:-}"
push="${2:-}"
release="${3:-}"

if [[ -z "${version}" ]]; then
  version="dev"
  push="true"
fi
version="${version#v}"
if [[ ! "${version}" =~ ^[A-Za-z0-9._-]+$ ]]; then
  echo "Invalid image version: ${version}" >&2
  exit 1
fi
if [[ "${push}" != "true" ]]; then
  push="false"
fi
if [[ "${push}" != "true" || "${release}" != "true" || "${version}" == *-SNAPSHOT || "${version}" == "dev" ]]; then
  release="false"
fi
echo "version=${version}"
echo "push=${push}"
echo "release=${release}"

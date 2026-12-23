#!/usr/bin/env bash
# Logic test for .github/image-tags.sh: which version an image run publishes and whether it moves the
# `latest` tags. Usage: scripts/test-image-tags.sh
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
script="${root}/.github/image-tags.sh"
failures=0

check() {
  local name="$1" expected="$2" actual
  shift 2
  actual="$("${script}" "$@" 2> /dev/null | paste -sd' ')"
  if [[ "${actual}" == "${expected}" ]]; then
    echo "ok:   ${name}"
  else
    echo "FAIL: ${name}: expected '${expected}', got '${actual}'"
    failures=$((failures + 1))
  fi
}

check "a push to main publishes dev" "version=dev push=true release=false" "" "" ""
check "a release publishes its tag and moves latest" "version=1.2.3 push=true release=true" 1.2.3 true true
check "the v prefix is dropped" "version=1.2.3 push=true release=true" v1.2.3 true true
check "a manual run never moves latest" "version=1.2.3 push=true release=false" 1.2.3 true ""
check "a manual run of a test tag never moves latest" "version=pr-1 push=true release=false" pr-1 true ""
check "a rehearsal pushes nothing" "version=1.2.3 push=false release=false" 1.2.3 false true
check "a snapshot is not a release" "version=1.2.3-SNAPSHOT push=true release=false" 1.2.3-SNAPSHOT true true
check "dev is not a release" "version=dev push=true release=false" dev true true
check "an invalid version is refused" "" "1.2 3" true true

if [[ "${failures}" -gt 0 ]]; then
  echo "${failures} failure(s)"
  exit 1
fi

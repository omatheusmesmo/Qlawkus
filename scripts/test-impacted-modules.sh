#!/usr/bin/env bash
# Logic test for .github/filter-modules.sh, .github/impacted-pl.sh and .github/native-modules.sh, the
# scripts that turn the Scalpel impacted set into the pull request test matrices. Usage: scripts/test-impacted-modules.sh
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
filter="${root}/.github/filter-modules.sh"
narrow="${root}/.github/impacted-pl.sh"
unowned="${root}/.github/unowned-changes.sh"
native="${root}/.github/native-modules.sh"
work="$(mktemp -d)"
trap 'rm -rf "${work}"' EXIT
failures=0

fail() { echo "FAIL: $1"; failures=$((failures + 1)); }
pass() { echo "ok:   $1"; }

expect() {
  local label="$1" want="$2" got="$3"
  if [ "${got}" = "${want}" ]; then pass "${label}"; else fail "${label}: wanted '${want}', got '${got}'"; fi
}

top='["client","messaging","docs","integration-tests"]'
its='["smoke","messaging","brag"]'

printf 'ALL\n' > "${work}/all"
expect "ALL keeps every top-level module" "${top}" "$(bash "${filter}" "${work}/all" "" "${top}")"
expect "ALL keeps every integration test" "${its}" "$(bash "${filter}" "${work}/all" "integration-tests" "${its}")"

printf 'messaging/slack/runtime\nmessaging/slack/deployment\nintegration-tests/messaging\ndocs\n' > "${work}/slack"
expect "a Slack change keeps its aggregator, the docs and the integration tests" \
  '["messaging","docs","integration-tests"]' "$(bash "${filter}" "${work}/slack" "" "${top}")"
expect "a Slack change runs only the messaging integration test" \
  '["messaging"]' "$(bash "${filter}" "${work}/slack" "integration-tests" "${its}")"

printf 'messaging-extra/runtime\n' > "${work}/prefix"
expect "a path sharing only a name prefix is not under the module" \
  '[]' "$(bash "${filter}" "${work}/prefix" "" '["messaging"]')"

printf 'integration-tests/smoke\n' > "${work}/itonly"
expect "an integration test change leaves the other aggregators out" \
  '["integration-tests"]' "$(bash "${filter}" "${work}/itonly" "" "${top}")"

impacted="messaging/slack/runtime messaging/slack/deployment integration-tests/messaging docs"
expect "the aggregator is narrowed to its impacted children" \
  "-pl slack/runtime,slack/deployment" "$(bash "${narrow}" messaging "${impacted}")"
expect "a module that is its own aggregator builds whole" "" "$(bash "${narrow}" docs "${impacted}")"
expect "ALL builds the whole aggregator" "" "$(bash "${narrow}" messaging ALL)"
expect "the aggregator named itself builds whole" "" "$(bash "${narrow}" messaging "messaging messaging/slack/runtime")"
expect "nothing under the aggregator builds whole" "" "$(bash "${narrow}" client "${impacted}")"
expect "a name prefix is not a child" "" "$(bash "${narrow}" messaging "messaging-extra/runtime")"

mkdir -p "${work}/repo/client" "${work}/repo/docker"
touch "${work}/repo/client/pom.xml"
report() { printf '{"changedFiles":%s}' "$1" > "${work}/report.json"; }
report '["client/runtime/src/main/java/A.java","pom.xml"]'
expect "files under a module and the root pom are owned" "" "$(bash "${unowned}" "${work}/report.json" "${work}/repo")"
report '["client/runtime/src/main/resources/default-soul.md"]'
expect "a resource under a module is owned, whatever its extension" "" "$(bash "${unowned}" "${work}/report.json" "${work}/repo")"
report '["run.sh","docker/postgres-init/01.sql","client/x.java"]'
expect "a root file and a directory with no pom are unowned" \
  "$(printf 'run.sh\ndocker/postgres-init/01.sql')" "$(bash "${unowned}" "${work}/report.json" "${work}/repo")"
report '[]'
expect "no changed files is not an unowned change" "" "$(bash "${unowned}" "${work}/report.json" "${work}/repo")"

mkdir -p "${work}/its/"{app,library,jvmonly}
echo '<project><packaging>quarkus</packaging></project>' > "${work}/its/app/pom.xml"
echo '<project><artifactId>library</artifactId></project>' > "${work}/its/library/pom.xml"
echo '<project><packaging>quarkus</packaging><quarkus.native.enabled>false</quarkus.native.enabled></project>' \
  > "${work}/its/jvmonly/pom.xml"
expect "only the modules that build a native image get a native job" \
  '["app"]' "$(bash "${native}" "${work}/its" '["library","app","jvmonly"]')"
expect "a module with no pom keeps its native job" '["gone"]' "$(bash "${native}" "${work}/its" '["gone"]')"
expect "no candidates is an empty matrix" '[]' "$(bash "${native}" "${work}/its" '[]')"

if [ "${failures}" -gt 0 ]; then
  echo "${failures} check(s) failed"
  exit 1
fi
echo "all passed"

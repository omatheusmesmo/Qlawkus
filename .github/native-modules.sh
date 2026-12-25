#!/usr/bin/env bash
# Keep the integration test modules that build a native image.
# Usage: native-modules.sh <integration-tests-dir> <candidates-json-array>
# Prints a compact JSON array, in input order. A module is left out only when its pom says so: it is not
# packaged as a Quarkus application, or it turns the native build off. Its tests run in the JVM matrix.
set -uo pipefail

dir="$1"
candidates="$2"

jq -r '.[]' <<<"$candidates" | while IFS= read -r module; do
  pom="$dir/$module/pom.xml"
  if [ -f "$pom" ]; then
    grep -q '<packaging>quarkus</packaging>' "$pom" || continue
    grep -q '<quarkus.native.enabled>false</quarkus.native.enabled>' "$pom" && continue
  fi
  printf '%s\n' "$module"
done | jq -R -s -c 'split("\n") | map(select(length > 0))'

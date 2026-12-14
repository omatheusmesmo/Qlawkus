#!/usr/bin/env bash
# Narrow the build of one aggregator to the impacted modules under it.
# Usage: impacted-pl.sh <aggregator> <impacted>
# <impacted> is the space-separated root-relative module paths, or ALL. Prints the Maven arguments
# ("-pl a,b") or nothing, which means build the whole aggregator: the paths hold no module below it,
# or name the aggregator itself, so its own pom or a module outside the reactor listing changed.
set -uo pipefail

aggregator="$1"
impacted="$2"

if [ "${impacted}" = "ALL" ]; then
  exit 0
fi

list=""
for path in ${impacted}; do
  if [ "${path}" = "${aggregator}" ]; then
    exit 0
  fi
  case "${path}" in
    "${aggregator}"/*) list="${list:+${list},}${path#"${aggregator}"/}" ;;
  esac
done

if [ -n "${list}" ]; then
  echo "-pl ${list}"
fi

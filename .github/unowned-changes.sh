#!/usr/bin/env bash
# List the changed files of a Scalpel report that belong to no module.
# Usage: unowned-changes.sh <scalpel-report.json> <repository-root>
# A file counts as owned when it sits under a top-level directory that holds a pom.xml, or is the
# root pom.xml itself (Scalpel tracks its properties and managed dependencies). Anything else lands
# on the root module, where Scalpel reports only a partial set of modules, so the caller must fall
# back to the full build when this prints a line.
set -uo pipefail

report="$1"
root="$2"

jq -r '.changedFiles[]?' "${report}" | while IFS= read -r file; do
  [ -z "${file}" ] && continue
  if [ "${file}" = "pom.xml" ]; then
    continue
  fi
  top="${file%%/*}"
  if [ "${top}" != "${file}" ] && [ -f "${root}/${top}/pom.xml" ]; then
    continue
  fi
  echo "${file}"
done

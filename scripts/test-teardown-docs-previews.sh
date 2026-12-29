#!/usr/bin/env bash
# Tests scripts/teardown-docs-previews.sh with a fake surge and a fake gh. Touches no network.
# Usage: scripts/test-teardown-docs-previews.sh
set -uo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
mkdir "$work/bin"
failures=0

cat > "$work/bin/surge" <<'SH'
#!/usr/bin/env bash
echo "surge $*" >> "$CALLS"
case "$1" in
  list) [ -z "${LIST_FAILS:-}" ] || exit 1; case " $* " in *" --all "*) cat "$DOMAINS" ;; *) head -n 1 "$DOMAINS" ;; esac ;;
  teardown) cat > /dev/null; [ "$2" != "${TEARDOWN_FAILS:-}" ] || { echo "Aborted - not the owner"; exit 1; } ;;
esac
SH
cat > "$work/bin/gh" <<'SH'
#!/usr/bin/env bash
echo "gh $*" >> "$CALLS"
case "$*" in
  "pr view 10 "*) echo CLOSED ;;
  "pr view 11 "*) echo OPEN ;;
  "pr view 12 "*) echo MERGED ;;
  "pr view "*) exit 1 ;;
  *"issues/10/comments"*) echo 501 ;;
esac
SH
chmod +x "$work/bin/surge" "$work/bin/gh"

run() {
  : > "$work/calls"
  out="$(env PATH="$work/bin:$PATH" CALLS="$work/calls" DOMAINS="$work/domains" SURGE_TOKEN=secret-token \
    GH_REPO=owner/repo "$@" "$here/teardown-docs-previews.sh" 2>&1)"
  status=$?
}

check() {
  local name="$1"
  shift
  if "$@"; then
    echo "ok   $name"
  else
    echo "FAIL $name (exit $status): $out"
    sed 's/^/     /' "$work/calls"
    failures=$((failures + 1))
  fi
}

called() { grep -qF -- "$1" "$work/calls"; }
not_called() { ! called "$1"; }
exited() { [ "$status" -eq "$1" ]; }
says() { [[ "$out" == *"$1"* ]]; }
quiet_about() { [[ "$out" != *"$1"* ]]; }

printf '%s\n' \
  '  2 days ago   qlawkus-docs-10-preview.surge.sh   surge.sh  Free' \
  '  2 days ago   qlawkus-docs-11-preview.surge.sh   surge.sh  Free' \
  '  2 days ago   qlawkus-docs-12-preview.surge.sh   surge.sh  Free' \
  '  2 days ago   qlawkus-docs-99-preview.surge.sh   surge.sh  Free' \
  '  2 days ago   my-qlawkus-docs-10-preview.surge.sh   surge.sh  Free' \
  '  2 days ago   someone-elses-site.surge.sh   surge.sh  Free' > "$work/domains"
run
check "a closed pull request loses its preview" called "surge teardown qlawkus-docs-10-preview.surge.sh"
check "a merged pull request loses its preview" called "surge teardown qlawkus-docs-12-preview.surge.sh"
check "an open pull request keeps its preview" not_called "surge teardown qlawkus-docs-11-preview.surge.sh"
check "a pull request that cannot be read keeps its preview" not_called "surge teardown qlawkus-docs-99-preview.surge.sh"
check "another site of the account is left alone" not_called "surge teardown my-qlawkus"
check "the preview comment says it expired" called "repos/owner/repo/issues/comments/501"
check "a pull request without a preview comment gets none" not_called "issues/12/comments -f"
check "a pull request that cannot be read fails the run" exited 1
check "the token is not printed" quiet_about secret-token

printf '%s\n' 'qlawkus-docs-10-preview.surge.sh' 'qlawkus-docs-12-preview.surge.sh' > "$work/domains"
run
check "a clean run ends well" exited 0

printf '\033[90m2 days ago\033[39m \033[1mqlawkus-docs-10-preview.surge.sh\033[22m\n' > "$work/domains"
run
check "colors in the list do not hide a preview" called "surge teardown qlawkus-docs-10-preview.surge.sh"

printf '%s\n' 'qlawkus-docs-10-preview.surge.sh' 'qlawkus-docs-12-preview.surge.sh' > "$work/domains"
run TEARDOWN_FAILS=qlawkus-docs-10-preview.surge.sh
check "one failed teardown does not stop the others" called "surge teardown qlawkus-docs-12-preview.surge.sh"
check "a failed teardown does not claim the preview expired" not_called "issues/comments/501"
check "a failed teardown fails the run" exited 1
check "a failed teardown says why" says "not the owner"

: > "$work/domains"
run
check "no preview is not an error" exited 0

run LIST_FAILS=1
check "a list that fails is an error" exited 1

[ "$failures" -eq 0 ] || { echo "$failures failed"; exit 1; }

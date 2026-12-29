#!/usr/bin/env bash
# The JVM and native services mount the same `workspace` volume at /home/default, so both images
# must run as the same user with the same HOME. Otherwise the native one cannot write the
# workspace the JVM image created, and its ~/.qlawkus state lands outside the volume (HOME=/).
set -euo pipefail

dir="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/docker"
jvm="$dir/Dockerfile.jvm-build"
native="$dir/Dockerfile.native-build"

last_user() { grep -E '^USER [0-9]+' "$1" | tail -1 | awk '{print $2}'; }

failed=0
jvm_user="$(last_user "$jvm")"
native_user="$(last_user "$native")"

if [ "$jvm_user" != "$native_user" ]; then
  echo "FAIL: JVM image runs as uid $jvm_user, native as uid $native_user (shared workspace volume)" >&2
  failed=1
fi

if ! grep -Eq '^ENV HOME=/home/default$' "$native"; then
  echo "FAIL: native image does not set HOME=/home/default, so ~/.qlawkus resolves outside the volume" >&2
  failed=1
fi

if ! grep -Eq '/home/default' "$native"; then
  echo "FAIL: native image never creates /home/default, so a fresh volume mounts root-owned" >&2
  failed=1
fi

for dockerfile in "$jvm" "$native"; do
  if ! grep -Eq '^ENV QLAWKUS_SHELL_RUN_AS=agentdev$' "$dockerfile"; then
    echo "FAIL: $(basename "$dockerfile") does not set QLAWKUS_SHELL_RUN_AS=agentdev, so commands would run as the agent" >&2
    failed=1
  fi
  if ! grep -Eq 'setup-run-as\.sh' "$dockerfile" || ! grep -Eq 'sudoers-qlawkus' "$dockerfile"; then
    echo "FAIL: $(basename "$dockerfile") does not install the run-as user and its sudoers rule" >&2
    failed=1
  fi
done

if ! grep -Eq '^#185 ALL=\(agentdev\) NOPASSWD: /usr/bin/env$' "$dir/sudoers-qlawkus"; then
  echo "FAIL: sudoers-qlawkus must hold exactly the rule that lets uid 185 become agentdev" >&2
  failed=1
fi

if ! grep -Fxq '#185 ALL=(root) NOPASSWD: /usr/local/sbin/qlawkus-egress-lock ""' "$dir/sudoers-qlawkus"; then
  echo "FAIL: sudoers-qlawkus must let uid 185 load the egress rule, with no argument" >&2
  failed=1
fi

if [ "$(grep -Evc '^(Defaults |$)' "$dir/sudoers-qlawkus")" -ne 2 ]; then
  echo "FAIL: sudoers-qlawkus holds a rule other than those two" >&2
  failed=1
fi

if grep -Eq '^Defaults[[:space:]]+setenv|SETENV|ALL=\(ALL' "$dir/sudoers-qlawkus"; then
  echo "FAIL: sudoers-qlawkus must not allow SETENV or another target user" >&2
  failed=1
fi

exit "$failed"

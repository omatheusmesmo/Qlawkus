#!/bin/sh
# Prepares the image for qlawkus.shell.run-as: a second user the agent's commands run as, the one
# sudo rule that lets uid 185 become that user, and a shared group for the workspace. Run as root at
# build time, from both Dockerfiles. It edits passwd and group directly so it needs no useradd.
set -eu

AGENT_UID=185
RUN_AS_USER=agentdev
RUN_AS_UID=1001
WORK_GROUP=qlawkus-work
WORK_GID=1010
HOME_DIR=/home/default

microdnf install -y --nodocs --setopt=install_weak_deps=0 sudo
microdnf clean all

agent_name="$(grep -m1 ":x:${AGENT_UID}:" /etc/passwd | cut -d: -f1 || true)"
if [ -z "${agent_name}" ]; then
  agent_name=qlawkus
  printf '%s:x:%s:0:Qlawkus agent:%s:/sbin/nologin\n' "${agent_name}" "${AGENT_UID}" "${HOME_DIR}" >> /etc/passwd
fi

printf '%s:x:%s:%s\n' "${WORK_GROUP}" "${WORK_GID}" "${agent_name}" >> /etc/group
printf '%s:x:%s:%s:Agent command user:/home/%s:/sbin/nologin\n' \
  "${RUN_AS_USER}" "${RUN_AS_UID}" "${WORK_GID}" "${RUN_AS_USER}" >> /etc/passwd

# sudo's PAM account check (pam_unix) fails with "cannot retrieve authentication info" for a user that has
# a passwd entry but none in shadow, which is how the lines above leave a user on ubi-minimal. Each user gets
# a locked shadow entry: it allows the account check and never a password login.
for user in "${agent_name}" "${RUN_AS_USER}"; do
  grep -q "^${user}:" /etc/shadow || printf '%s:!!:::::::\n' "${user}" >> /etc/shadow
done

install -d -o "${RUN_AS_UID}" -g "${WORK_GID}" -m 0700 "/home/${RUN_AS_USER}"
install -d -o "${AGENT_UID}" -g 0 -m 0771 "${HOME_DIR}"
install -d -o "${AGENT_UID}" -g "${WORK_GID}" -m 2770 "${HOME_DIR}/workspace"

install -o root -g root -m 0440 /tmp/sudoers-qlawkus /etc/sudoers.d/qlawkus
visudo -c -f /etc/sudoers.d/qlawkus

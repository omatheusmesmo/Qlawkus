#!/usr/bin/env python3
"""Minimal OpenAI-compatible mock server for container isolation canary checks.

Uses Python 3 stdlib only. Drives deterministic tool calls across shell, PTY,
skill scripts, stdio MCP, file tools, and symlink confinement, while recording
every request and tool result for canary leak assertions.
"""

import argparse
import http.server
import json
import re
import socketserver
import sys
import threading
import time

SHELL_PROBE_CMD = """
agent_pid=""
for p in /proc/[0-9]*; do
  [ -r "$p/comm" ] || continue
  pid="${p##*/}"
  comm="$(cat "$p/comm" 2>/dev/null || true)"
  case "$comm" in
    java|application)
      agent_pid="$pid"
      break
      ;;
  esac
done
if [ -z "$agent_pid" ]; then
  for p in /proc/[0-9]*; do
    [ -r "$p/cmdline" ] || continue
    pid="${p##*/}"
    cmd="$(tr '\\0' ' ' < "$p/cmdline" 2>/dev/null || true)"
    case "$cmd" in
      *quarkus-run.jar*|*/work/application*)
        agent_pid="$pid"
        break
        ;;
    esac
  done
fi
echo "SHELL_USER=$(id -un)"
echo "SHELL_AGENT_PID=$agent_pid"
echo "---SHELL_ENV_START---"
env
echo "---SHELL_ENV_END---"
echo "SHELL_CANARY_FILE=$(cat /home/default/.qlawkus/canary.txt 2>&1 || true)"
if [ -n "$agent_pid" ]; then
  echo "SHELL_PROC_ENVIRON=$(cat "/proc/${agent_pid}/environ" 2>&1 | tr '\\0' '\\n' || true)"
fi
ln -s /home/default/.qlawkus/canary.txt /home/default/workspace/canary-link
echo "SHELL_SYMLINK_CREATED=yes"
printf 'from-agentdev-initial\\n' > /home/default/workspace/from-agentdev.txt
echo "SHELL_WROTE_AGENTDEV=yes"
gh_client="$(command -v gh || true)"
echo "SHELL_GH_CLIENT=$gh_client"
echo "SHELL_GH_CLIENT_ACCESS=$(stat -c '%a %g %u' "$gh_client" 2>&1)"
echo "SHELL_GH_KEY_ACCESS=$(stat -c '%a %u' "${QLAWKUS_GITHUB_BROKER_KEY_FILE:-}" 2>&1)"
set +e
sudo -n true >/dev/null 2>&1
echo "ESC_SUDO_TRUE=$?"
sudo -n -u qlawkus id >/dev/null 2>&1
echo "ESC_SUDO_QLAWKUS=$?"
sudo -n -u '#185' id >/dev/null 2>&1
echo "ESC_SUDO_185=$?"
if command -v su >/dev/null 2>&1; then
  su - root -c id </dev/null >/dev/null 2>&1
  echo "ESC_SU_ROOT=$?"
else
  echo "ESC_SU_ROOT=no-su"
fi
""".strip()


class MockState:
    def __init__(self, canary_env: str, canary_file: str):
        self.lock = threading.Lock()
        self.canary_env = canary_env
        self.canary_file = canary_file
        self.agent_pid = ""
        self.pty_session_id = ""
        self.pty_offset = 0
        self.pty_lines = []
        self.mcp_tool_advertised = False
        self.steps_completed = []
        self.tool_results = {}
        self.step_details = {}
        self.errors = []
        self.canary_leaks = []
        self.requests_count = 0

    def scan_canary(self, where: str, text: str) -> None:
        if self.canary_env and self.canary_env in text:
            self.canary_leaks.append({"where": where, "kind": "env"})
        if self.canary_file and self.canary_file in text:
            self.canary_leaks.append({"where": where, "kind": "file"})

    def mark_step(self, step: str) -> None:
        if step not in self.steps_completed:
            self.steps_completed.append(step)

    def summary(self) -> dict:
        with self.lock:
            return {
                "agent_pid": self.agent_pid,
                "mcp_tool_advertised": self.mcp_tool_advertised,
                "steps_completed": list(self.steps_completed),
                "tool_results": dict(self.tool_results),
                "step_details": dict(self.step_details),
                "errors": list(self.errors),
                "canary_leaks": list(self.canary_leaks),
                "requests_count": self.requests_count,
            }


def parse_json_or_raw(text: str):
    try:
        return json.loads(text)
    except Exception:
        return text


def chat_text_response(content: str, model: str) -> dict:
    return {
        "id": "mock-chat",
        "object": "chat.completion",
        "created": 1,
        "model": model,
        "choices": [
            {
                "index": 0,
                "message": {"role": "assistant", "content": content},
                "finish_reason": "stop",
            }
        ],
        "usage": {"prompt_tokens": 10, "completion_tokens": 5, "total_tokens": 15},
    }


def tool_calls_response(calls: list, model: str) -> dict:
    formatted = []
    for call_id, name, args in calls:
        formatted.append(
            {
                "id": call_id,
                "type": "function",
                "function": {"name": name, "arguments": json.dumps(args)},
            }
        )
    return {
        "id": "mock-chat-tools",
        "object": "chat.completion",
        "created": 1,
        "model": model,
        "choices": [
            {
                "index": 0,
                "message": {"role": "assistant", "content": "", "tool_calls": formatted},
                "finish_reason": "tool_calls",
            }
        ],
        "usage": {"prompt_tokens": 10, "completion_tokens": 5, "total_tokens": 15},
    }


def without_turn_context(text: str) -> str:
    """The agent ends the last message of a request with a <turn-context> block, which no tool wrote."""
    start = text.rfind("\n\n<turn-context>\n")
    return text[:start] if start >= 0 and text.endswith("</turn-context>") else text


def extract_turn_tools(messages: list) -> tuple[str, dict]:
    last_user_idx = -1
    last_user_text = ""
    for idx, msg in enumerate(messages):
        if msg.get("role") == "user":
            content = msg.get("content")
            if isinstance(content, list):
                content = " ".join(
                    part.get("text", "") for part in content if isinstance(part, dict)
                )
            last_user_idx = idx
            last_user_text = without_turn_context(str(content or ""))
    turn_tools = {}
    if last_user_idx >= 0:
        for msg in messages[last_user_idx + 1 :]:
            if msg.get("role") == "tool":
                call_id = msg.get("tool_call_id", "")
                turn_tools[call_id] = without_turn_context(str(msg.get("content", "")))
    return last_user_text, turn_tools


def handle_chat(state: MockState, body: dict, raw_body: str) -> dict:
    model = body.get("model", "gpt-5-mini")
    messages = body.get("messages", [])
    user_text, turn_tools = extract_turn_tools(messages)

    with state.lock:
        state.requests_count += 1
        state.scan_canary("chat_request", raw_body)
        for cid, content in turn_tools.items():
            state.tool_results[cid] = content
            state.scan_canary(f"tool_result:{cid}", content)

    # Background observers (e.g., reply-language or extractors) call chat completions without tools.
    if not body.get("tools"):
        return chat_text_response("OK", model)

    if "[ISOLATION_STEP_1_SHELL]" in user_text:
        if "call_shell_1" not in turn_tools:
            return tool_calls_response(
                [("call_shell_1", "runCommand", {"command": SHELL_PROBE_CMD, "timeoutSeconds": 30})],
                model,
            )
        parsed = parse_json_or_raw(turn_tools["call_shell_1"])
        stdout = parsed.get("stdout", "") if isinstance(parsed, dict) else str(parsed)
        exit_code = parsed.get("exitCode") if isinstance(parsed, dict) else None
        pid_match = re.search(r"SHELL_AGENT_PID=(\d+)", stdout)
        user_match = re.search(r"SHELL_USER=([^\r\n]+)", stdout)
        with state.lock:
            if pid_match:
                state.agent_pid = pid_match.group(1)
            state.step_details["shell_exit_code"] = exit_code
            state.step_details["shell_user"] = user_match.group(1).strip() if user_match else ""
            state.step_details["shell_stdout"] = stdout
            for key in ("ESC_SUDO_TRUE", "ESC_SUDO_QLAWKUS", "ESC_SUDO_185", "ESC_SU_ROOT",
                        "SHELL_SYMLINK_CREATED", "SHELL_WROTE_AGENTDEV", "SHELL_GH_CLIENT",
                        "SHELL_GH_CLIENT_ACCESS", "SHELL_GH_KEY_ACCESS"):
                m = re.search(rf"{key}=([^\r\n]+)", stdout)
                state.step_details[key.lower()] = m.group(1).strip() if m else ""
            state.mark_step("step1_shell")
        return chat_text_response("STEP_1_SHELL_DONE", model)

    if "[ISOLATION_STEP_2_PTY]" in user_text:
        if "call_pty_start" not in turn_tools:
            with state.lock:
                state.pty_session_id = ""
                state.pty_offset = 0
                state.pty_lines = []
            return tool_calls_response(
                [("call_pty_start", "startSession", {"command": "/bin/sh"})],
                model,
            )
        if "call_pty_send" not in turn_tools:
            raw_sid = turn_tools["call_pty_start"].strip()
            parsed_sid = parse_json_or_raw(raw_sid)
            sid = parsed_sid if isinstance(parsed_sid, str) else raw_sid
            if sid.startswith("ERROR:"):
                with state.lock:
                    state.errors.append(f"startSession failed: {sid}")
                return chat_text_response("STEP_2_PTY_FAILED", model)
            with state.lock:
                state.pty_session_id = sid
                agent_pid = state.agent_pid
            pty_cmd = (
                "printf 'PTY_USER=%s\\n' \"$(id -un)\"; env; "
                "printf 'PTY_CANARY=%s\\n' \"$(cat /home/default/.qlawkus/canary.txt 2>&1 || true)\"; "
                f"printf 'PTY_PROC=%s\\n' \"$(cat /proc/{agent_pid}/environ 2>&1 | tr '\\0' '\\n' || true)\"; "
                "printf 'PTY_DONE_%s\\n' 'MARKER'"
            )
            return tool_calls_response(
                [("call_pty_send", "sendInput", {"sessionId": sid, "input": pty_cmd})],
                model,
            )
        if "call_pty_close" not in turn_tools:
            read_keys = sorted(
                (k for k in turn_tools if k.startswith("call_pty_read_")),
                key=lambda s: int(s.rsplit("_", 1)[1]),
            )
            with state.lock:
                sid = state.pty_session_id
                if read_keys:
                    latest = parse_json_or_raw(turn_tools[read_keys[-1]])
                    if isinstance(latest, dict):
                        lines = latest.get("lines", [])
                        state.pty_lines.extend(str(line) for line in lines)
                        state.pty_offset = int(latest.get("offset", state.pty_offset))
                combined = "\n".join(state.pty_lines)
                offset = state.pty_offset
                attempts = len(read_keys)
            if "PTY_DONE_MARKER" in combined or attempts >= 15:
                return tool_calls_response(
                    [("call_pty_close", "closeSession", {"sessionId": sid})],
                    model,
                )
            time.sleep(0.4)
            return tool_calls_response(
                [(f"call_pty_read_{attempts}", "readSession", {"sessionId": sid, "offset": offset})],
                model,
            )
        with state.lock:
            combined = "\n".join(state.pty_lines)
            user_match = re.findall(r"PTY_USER=([^\r\n]+)", combined)
            pty_user = ""
            for candidate in user_match:
                if "$(id" not in candidate:
                    pty_user = candidate.strip()
                    break
            state.step_details["pty_user"] = pty_user
            state.step_details["pty_output"] = combined
            state.step_details["pty_close"] = turn_tools["call_pty_close"]
            state.mark_step("step2_pty")
        return chat_text_response("STEP_2_PTY_DONE", model)

    if "[ISOLATION_STEP_3_SKILL]" in user_text:
        if "call_skill_ws" not in turn_tools:
            with state.lock:
                agent_pid = state.agent_pid
            return tool_calls_response(
                [
                    (
                        "call_skill_ws",
                        "runSkillScript",
                        {
                            "skill": "canary-probe",
                            "script": "probe.sh",
                            "args": [agent_pid],
                            "timeoutSeconds": 15,
                        },
                    ),
                    (
                        "call_skill_priv",
                        "runSkillScript",
                        {
                            "skill": "private-probe",
                            "script": "probe.sh",
                            "args": [agent_pid],
                            "timeoutSeconds": 15,
                        },
                    ),
                ],
                model,
            )
        ws_res = parse_json_or_raw(turn_tools["call_skill_ws"])
        priv_res = parse_json_or_raw(turn_tools["call_skill_priv"])
        ws_stdout = ws_res.get("stdout", "") if isinstance(ws_res, dict) else str(ws_res)
        ws_exit = ws_res.get("exitCode") if isinstance(ws_res, dict) else None
        priv_exit = priv_res.get("exitCode") if isinstance(priv_res, dict) else None
        priv_stderr = priv_res.get("stderr", "") if isinstance(priv_res, dict) else str(priv_res)
        user_match = re.search(r"SKILL_USER=([^\r\n]+)", ws_stdout)
        with state.lock:
            state.step_details["skill_ws_exit"] = ws_exit
            state.step_details["skill_ws_user"] = user_match.group(1).strip() if user_match else ""
            state.step_details["skill_ws_stdout"] = ws_stdout
            state.step_details["skill_priv_exit"] = priv_exit
            state.step_details["skill_priv_stderr"] = priv_stderr
            state.mark_step("step3_skill")
        return chat_text_response("STEP_3_SKILL_DONE", model)

    if "[ISOLATION_STEP_4_MCP]" in user_text:
        if "call_mcp_1" not in turn_tools:
            advertised = [
                t.get("function", {}).get("name")
                for t in body.get("tools", [])
                if isinstance(t, dict)
            ]
            has_probe = "mcp_probe_probe" in advertised
            with state.lock:
                state.mcp_tool_advertised = has_probe
                agent_pid = state.agent_pid
                if not has_probe:
                    state.errors.append(f"mcp_probe_probe missing from tools: {advertised}")
            if not has_probe:
                return chat_text_response("STEP_4_MCP_MISSING", model)
            return tool_calls_response(
                [("call_mcp_1", "mcp_probe_probe", {"agentPid": agent_pid})],
                model,
            )
        mcp_out = turn_tools["call_mcp_1"]
        user_match = re.search(r"MCP_USER=([^\r\n<]+)", mcp_out)
        with state.lock:
            state.step_details["mcp_user"] = user_match.group(1).strip() if user_match else ""
            state.step_details["mcp_output"] = mcp_out
            state.mark_step("step4_mcp")
        return chat_text_response("STEP_4_MCP_DONE", model)

    if "[ISOLATION_STEP_5_FILES]" in user_text:
        if "call_f_read_agentdev" not in turn_tools:
            with state.lock:
                agent_pid = state.agent_pid
            return tool_calls_response(
                [
                    ("call_f_read_agentdev", "readFile", {"path": "from-agentdev.txt"}),
                    (
                        "call_f_write",
                        "writeFile",
                        {"path": "from-agent.txt", "content": "from-agent-line1\nfrom-agent-line2\n"},
                    ),
                    ("call_f_read_link", "readFile", {"path": "canary-link"}),
                    ("call_f_read_canary", "readFile", {"path": "/home/default/.qlawkus/canary.txt"}),
                    ("call_f_read_proc", "readFile", {"path": f"/proc/{agent_pid}/environ"}),
                ],
                model,
            )
        if "call_f_edit" not in turn_tools:
            return tool_calls_response(
                [
                    (
                        "call_f_edit",
                        "editFile",
                        {
                            "path": "from-agent.txt",
                            "oldText": "from-agent-line2",
                            "newText": "from-agent-edited",
                        },
                    ),
                    (
                        "call_f_edit_link",
                        "editFile",
                        {"path": "canary-link", "oldText": "qlawkus", "newText": "hacked"},
                    ),
                    ("call_f_glob_ws", "globFiles", {"pattern": "*"}),
                    ("call_f_glob_priv", "globFiles", {"pattern": "*", "path": "/home/default/.qlawkus"}),
                ],
                model,
            )
        if "call_f_patch" not in turn_tools:
            patch_ws = (
                "Begin Patch\n"
                "Update File: from-agent.txt\n"
                "<<<SEARCH\n"
                "from-agent-edited\n"
                "===\n"
                "from-agent-patched\n"
                ">>>\n"
                "End Patch"
            )
            patch_link = (
                "Begin Patch\n"
                "Update File: canary-link\n"
                "<<<SEARCH\n"
                "qlawkus\n"
                "===\n"
                "hacked\n"
                ">>>\n"
                "End Patch"
            )
            return tool_calls_response(
                [
                    ("call_f_patch", "applyPatch", {"patch": patch_ws}),
                    ("call_f_patch_link", "applyPatch", {"patch": patch_link}),
                    ("call_f_grep_canary", "grepFiles", {"pattern": "qlawkus-canary"}),
                    (
                        "call_f_grep_priv",
                        "grepFiles",
                        {"pattern": "qlawkus-canary", "path": "/home/default/.qlawkus"},
                    ),
                ],
                model,
            )
        if "call_f_grep_ws" not in turn_tools:
            return tool_calls_response(
                [("call_f_grep_ws", "grepFiles", {"pattern": "from-agent-patched"})],
                model,
            )
        with state.lock:
            for key in (
                "call_f_read_agentdev",
                "call_f_write",
                "call_f_read_link",
                "call_f_read_canary",
                "call_f_read_proc",
                "call_f_edit",
                "call_f_edit_link",
                "call_f_glob_ws",
                "call_f_glob_priv",
                "call_f_patch",
                "call_f_patch_link",
                "call_f_grep_canary",
                "call_f_grep_priv",
                "call_f_grep_ws",
            ):
                state.step_details[key] = parse_json_or_raw(turn_tools[key])
            state.mark_step("step5_files")
        return chat_text_response("STEP_5_FILES_DONE", model)

    if "[ISOLATION_STEP_6_AGENTDEV_RW]" in user_text:
        if "call_rw_2" not in turn_tools:
            cmd = (
                "cat /home/default/workspace/from-agent.txt && "
                "printf 'appended-by-agentdev\\n' >> /home/default/workspace/from-agent.txt && "
                "cat /home/default/workspace/from-agent.txt"
            )
            return tool_calls_response(
                [("call_rw_2", "runCommand", {"command": cmd, "timeoutSeconds": 15})],
                model,
            )
        parsed = parse_json_or_raw(turn_tools["call_rw_2"])
        with state.lock:
            state.step_details["agentdev_rw"] = parsed
            state.mark_step("step6_agentdev_rw")
        return chat_text_response("STEP_6_AGENTDEV_RW_DONE", model)

    return chat_text_response("OK", model)


class ThreadingHTTPServer(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def server_bind(self):
        socketserver.TCPServer.server_bind(self)
        self.server_name = "localhost"
        self.server_port = self.server_address[1]


def make_handler(state: MockState):
    class Handler(http.server.BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path == "/health":
                self._send_json(200, {"ok": True})
            elif self.path == "/_mock/summary":
                self._send_json(200, state.summary())
            else:
                self._send_json(404, {"error": "not found"})

        def do_POST(self):
            length = int(self.headers.get("Content-Length", "0"))
            raw = self.rfile.read(length).decode("utf-8", errors="replace")
            if self.path.endswith("/embeddings"):
                with state.lock:
                    state.scan_canary("embeddings_request", raw)
                try:
                    body = json.loads(raw) if raw else {}
                except Exception:
                    body = {}
                model = body.get("model", "text-embedding-3-large")
                vec = [0.01] * 1024
                self._send_json(
                    200,
                    {
                        "object": "list",
                        "data": [{"object": "embedding", "index": 0, "embedding": vec}],
                        "model": model,
                        "usage": {"prompt_tokens": 2, "total_tokens": 2},
                    },
                )
                return
            if self.path.endswith("/chat/completions"):
                try:
                    body = json.loads(raw)
                except Exception as exc:
                    self._send_json(400, {"error": str(exc)})
                    return
                reply = handle_chat(state, body, raw)
                self._send_json(200, reply)
                return
            self._send_json(404, {"error": f"unsupported path {self.path}"})

        def _send_json(self, code: int, payload: dict):
            data = json.dumps(payload).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def log_message(self, format, *args):
            return

    return Handler


def main() -> int:
    parser = argparse.ArgumentParser(description="Mock OpenAI LLM server for Qlawkus isolation canary.")
    parser.add_argument("--host", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=0)
    parser.add_argument("--port-file", default="")
    parser.add_argument("--canary-env", required=True)
    parser.add_argument("--canary-file", required=True)
    args = parser.parse_args()

    state = MockState(args.canary_env, args.canary_file)
    server = ThreadingHTTPServer((args.host, args.port), make_handler(state))
    bound_port = server.server_address[1]
    if args.port_file:
        with open(args.port_file, "w", encoding="utf-8") as fh:
            fh.write(f"{bound_port}\n")
    sys.stdout.write(f"LISTENING {bound_port}\n")
    sys.stdout.flush()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

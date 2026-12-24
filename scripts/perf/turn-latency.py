#!/usr/bin/env python3
"""Measures what the agent adds to a streamed turn: time to the first text and to the end of the reply.

    scripts/perf/turn-latency.py --label full-app [--turns 20] [--md] -- COMMAND [ARGUMENT...]

COMMAND starts the agent: a native runner, or java -jar quarkus-run.jar. It runs on an empty state in a throwaway
home, with none of your environment, against scripted-model.py on the same machine, which answers at once. So the
time is the agent's own, and no provider is called. Two kinds of turn are measured, after a warm-up of each: a
greeting (one model call) and a chain of two tools (three model calls). Every turn is a new conversation. A request
that only lists the conversations is timed too: it is the part of every turn that checks the password.

Prints one JSON object. --md also writes table rows to standard error. Linux, python3 standard library only.
"""

import argparse
import base64
import json
import os
import pathlib
import socket
import statistics
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

HERE = pathlib.Path(__file__).resolve().parent
SCENARIOS = {"greeting": "Good morning", "tool chain": "[tool-chain] List the workspace"}
REPLY = "Scripted reply."
READY_TIMEOUT = 120
STATE = {"QLAWKUS_AGENT_STATE_ROOT": "state", "QLAWKUS_AGENT_FACTS_ROOT": "facts",
         "QLAWKUS_AGENT_EPISODIC_ROOT": "journals", "QLAWKUS_AGENT_WORKING_MEMORY_ROOT": "working-memory",
         "QLAWKUS_SKILLS_ROOTS": "skills", "QLAWKUS_SECRETS_KEYSTORE_PATH": "secrets.p12",
         "QLAWKUS_RUNTIME_OVERRIDE_PATH": "agent.runtime.yml"}


def free_port():
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


def wait_for(ready, process, what, seconds):
    deadline = time.monotonic() + seconds
    while not ready():
        if process.poll() is not None:
            raise RuntimeError(f"{what} exited with status {process.returncode}")
        if time.monotonic() > deadline:
            raise RuntimeError(f"{what} was not ready after {seconds} seconds")
        time.sleep(0.02)


def answers(url):
    try:
        with urllib.request.urlopen(url, timeout=5):
            return True
    except (urllib.error.URLError, OSError):
        return False


def post(url, login, payload, accept):
    headers = {"Authorization": f"Basic {login}", "Content-Type": "application/json", "Accept": accept}
    return urllib.request.urlopen(urllib.request.Request(url, json.dumps(payload).encode(), headers), timeout=120)


def turn(base, login, message):
    """Seconds until the first text of the reply and until the stream ends, in a conversation of its own."""
    with post(f"{base}/api/sessions", login, {}, "application/json") as created:
        session = json.load(created)["id"]
    started = time.perf_counter()
    first, text, event = None, [], None
    with post(f"{base}/api/chat", login, {"message": message, "sessionId": session}, "text/event-stream") as stream:
        for raw in stream:
            line = raw.decode().rstrip("\r\n")
            if line.startswith("event:"):
                event = line[6:].strip()
            elif line.startswith("data:") and event is None:
                first = first or time.perf_counter() - started
                text.append(line[5:])
            elif not line:
                event = None
    total = time.perf_counter() - started
    if "".join(text).replace(" ", "") != REPLY.replace(" ", ""):
        raise RuntimeError(f"unexpected reply to {message!r}: {''.join(text)[:200]!r}")
    return first, total


def signed_in_request(base, login):
    """Seconds of a request that checks the password and does next to nothing else."""
    listing = urllib.request.Request(f"{base}/api/sessions", headers={"Authorization": f"Basic {login}"})
    started = time.perf_counter()
    with urllib.request.urlopen(listing, timeout=120) as response:
        response.read()
    return time.perf_counter() - started


def milliseconds(values):
    return round(statistics.median(values) * 1000, 1)


def measure(base, login, turns):
    signed_in_request(base, login)
    result = {"request_ms": milliseconds([signed_in_request(base, login) for _ in range(turns)]), "scenarios": {}}
    for scenario, message in SCENARIOS.items():
        warm_up = turn(base, login, message)
        times = [turn(base, login, message) for _ in range(turns)]
        result["scenarios"][scenario] = {
            "first_turn_text_ms": milliseconds([warm_up[0]]),
            "text_ms": milliseconds([first for first, _ in times]),
            "total_ms": milliseconds([total for _, total in times]),
            "total_max_ms": round(max(total for _, total in times) * 1000, 1),
        }
    return result


def run(options, work):
    port_file = work / "model-port"
    for folder in ("home", "workspace"):
        (work / folder).mkdir()
    with open(work / "model.log", "wb") as model_log, open(work / "agent.log", "wb") as agent_log:
        model = subprocess.Popen([sys.executable, HERE / "scripted-model.py", "--port-file", port_file],
                                 stdout=model_log, stderr=subprocess.STDOUT)
        agent = None
        try:
            wait_for(lambda: port_file.exists() and port_file.read_text(), model, "the scripted model", 10)
            url = f"http://127.0.0.1:{port_file.read_text()}/v1"
            port = free_port()
            environment = {"PATH": os.environ["PATH"], "LANG": "C.UTF-8", "HOME": str(work / "home"),
                           "JAVA_TOOL_OPTIONS": f"-Duser.home={work / 'home'}",
                           "QUARKUS_HTTP_HOST": "127.0.0.1", "QUARKUS_HTTP_PORT": str(port),
                           "QUARKUS_MANAGEMENT_HOST": "127.0.0.1", "QUARKUS_MANAGEMENT_PORT": str(free_port()),
                           "LLM_KIND": "openai", "LLM_API_KEY": "scripted", "LLM_BASE_URL": url,
                           "LLM_EMBEDDING_BASE_URL": url, "QLAWKUS_STARTUP_THOUGHT_ENABLED": "false",
                           "QLAWKUS_HEARTBEAT_ENABLED": "false",
                           **{name: str(work / path) for name, path in STATE.items()}, **dict(pair.split("=", 1) for pair in options.env)}
            agent = subprocess.Popen(options.command, cwd=work / "workspace", env=environment, stdout=agent_log,
                                     stderr=subprocess.STDOUT)
            base = f"http://127.0.0.1:{port}"
            wait_for(lambda: answers(f"{base}/q/health/ready"), agent, "the agent", READY_TIMEOUT)
            login = base64.b64encode(f"qlawkus:{options.password}".encode()).decode()
            return measure(base, login, options.turns)
        except (RuntimeError, OSError) as error:
            agent_log.flush()
            tail = (work / "agent.log").read_text(errors="replace").splitlines()[-15:]
            sys.exit("\n".join([f"error: {error}", *(line[:400] for line in tail)]))
        finally:
            for process in (agent, model):
                if process:
                    process.terminate()
                    try:
                        process.wait(20)
                    except subprocess.TimeoutExpired:
                        process.kill()
                        process.wait()


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--label", required=True)
    parser.add_argument("--turns", type=int, default=20)
    parser.add_argument("--password", default="dev")
    parser.add_argument("--env", action="append", default=[], metavar="KEY=VALUE", help="setting for the agent")
    parser.add_argument("--md", action="store_true", help="also write table rows to standard error")
    parser.add_argument("command", nargs="+", help="command that starts the agent, after --")
    options = parser.parse_args()
    options.command = [str(pathlib.Path(part).resolve()) if pathlib.Path(part).is_file() else part
                       for part in options.command]
    with tempfile.TemporaryDirectory(prefix="turn-latency-") as work:
        result = run(options, pathlib.Path(work))
    print(json.dumps({"label": options.label, "turns": options.turns, **result}))
    if options.md:
        for scenario, times in result["scenarios"].items():
            print(f"| {options.label} | {scenario} | {times['first_turn_text_ms']} ms | {times['text_ms']} ms "
                  f"| {times['total_ms']} ms | {times['total_max_ms']} ms "
                  f"| {result['request_ms']} ms |", file=sys.stderr)


if __name__ == "__main__":
    main()

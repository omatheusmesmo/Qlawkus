#!/usr/bin/env python3
"""Measures start, memory and turn cost of an image against a state written by generate-state.py.

    scripts/perf/measure-growth.py IMAGE --label facts-1000 [--runs 3] [--turns 5] -- --facts 1000

Needs Docker on Linux and python3 on the host, standard library only. Each run boots a new container on a new
copy of the state, sends one warm-up turn and then the measured ones to a scripted model that answers at once.
After each turn it waits until the process is idle, because the memory writes happen after the reply.
Prints one JSON line per run. Every container is called growth-* and is removed at the end.
"""

import argparse
import base64
import json
import os
import pathlib
import re
import shutil
import statistics
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request

HERE = pathlib.Path(__file__).resolve().parent
MODEL, AGENT = "growth-model", "growth-agent"
PYTHON_IMAGE = "python:3.13-alpine"
DEV_HASH = ("$argon2id$v=19$m=19456,t=2,p=1$fukXIsitf4yIZrwHAFFP7A$"
            "lzdo9BmLtsfQN7xT7PdUe8auPVSlpQ3xx/wMesqUvFc")
TICKS = os.sysconf("SC_CLK_TCK")


def docker(*args, check=True):
    return subprocess.run(["docker", *args], check=check, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                          text=True).stdout.strip()


def request(url, body=None, password=""):
    login = base64.b64encode(f"qlawkus:{password}".encode()).decode()
    headers = {"Authorization": f"Basic {login}", "Content-Type": "application/json"} if body else {}
    data = json.dumps(body).encode() if body else None
    with urllib.request.urlopen(urllib.request.Request(url, data, headers), timeout=600) as response:
        return response.read().decode()


def cpu(pid):
    fields = pathlib.Path(f"/proc/{pid}/stat").read_text().rsplit(")", 1)[1].split()
    return (int(fields[11]) + int(fields[12])) / TICKS


def memory(pid, key="VmRSS"):
    return round(int(re.search(rf"{key}:\s+(\d+)", pathlib.Path(f"/proc/{pid}/status").read_text())[1]) / 1024)


def settle(pid):
    """Waits for two seconds in a row that use less than 5% of one core."""
    quiet = 0
    while quiet < 2:
        before = cpu(pid)
        time.sleep(1)
        quiet = quiet + 1 if cpu(pid) - before < 0.05 else 0


def copy(source, target):
    """Links the facts, which the agent never rewrites, so that only the rest costs a copy."""
    if pathlib.Path(source).parent.name == "facts" and source.endswith(".md"):
        return os.link(source, target)
    return shutil.copy2(source, target)


def median(values, digits=0):
    return round(statistics.median(values), digits) if values else None


def run(options, state, work):
    home = work / "run"
    shutil.copytree(state, home, copy_function=copy)
    (home / "workspace").mkdir()
    base = f"http://127.0.0.1:{options.port}"
    settings = {"QUARKUS_HTTP_PORT": 8080, "LLM_KIND": options.kind, "LLM_API_KEY": "scripted",
                "LLM_BASE_URL": "http://127.0.0.1:9999/v1", "QLAWKUS_ADMIN_PASSWORD_HASH": DEV_HASH,
                "QLAWKUS_STARTUP_THOUGHT_ENABLED": "false", "QLAWKUS_HEARTBEAT_ENABLED": "false",
                "QLAWKUS_SHELL_RUN_AS": "", "JAVA_OPTS": "-Duser.home=/home/default"}
    env = [part for key, value in settings.items() for part in ("-e", f"{key}={value}")]
    env += [part for value in options.env for part in ("-e", value)]
    started = time.monotonic()
    docker("run", "-d", "--name", AGENT, "--network", f"container:{MODEL}", "--memory", options.memory,
           "--memory-swap", options.memory, "--user", f"{os.getuid()}:0", *env,
           "-v", f"{home}:/home/default", *options.docker, options.image, *options.command)
    result = {"label": options.label}
    try:
        while True:
            try:
                request(f"{base}/q/health/ready")
                break
            except (urllib.error.URLError, OSError):
                if docker("inspect", "-f", "{{.State.Running}}", AGENT) != "true":
                    raise RuntimeError("the agent exited") from None
                if time.monotonic() - started > 300:
                    raise RuntimeError("not ready after 300 seconds") from None
                time.sleep(0.02)
        result["ready_s"] = round(time.monotonic() - started, 2)
        pid = docker("inspect", "-f", "{{.State.Pid}}", AGENT)
        settle(pid)
        result["rss_ready"] = memory(pid)
        result["cpu_ready_s"] = round(cpu(pid), 1)
        latency, busy = [], []
        for turn in range(options.turns + 1):
            cpu_before, sent = cpu(pid), time.monotonic()
            request(f"{base}/api/chat/sync", {"message": f"Example message {turn} of run {started}"},
                    options.password)
            latency.append((time.monotonic() - sent) * 1000)
            settle(pid)
            busy.append(cpu(pid) - cpu_before)
        result.update(first_turn_ms=round(latency[0]), turn_ms=median(latency[1:]), turn_max_ms=round(max(latency[1:])),
                      turn_cpu_s=median(busy[1:], 2),
                      rss_turns=memory(pid), rss_peak=memory(pid, "VmHWM"))
        sizes = re.findall(r"/chat/completions 200 (\d+)", docker("logs", MODEL))
        result["prompt_kb"] = round(max(map(int, sizes)) / 1000, 1)
    except (RuntimeError, OSError) as error:
        result.update(error=str(error), oom=docker("inspect", "-f", "{{.State.OOMKilled}}", AGENT))
    log = docker("logs", AGENT, check=False)
    loaded = re.search(r"loaded (\d+) segments", log)
    result["segments"] = int(loaded[1]) if loaded else None
    if "error" in result:
        print("\n".join(line[:400] for line in log.splitlines()[-15:]), file=sys.stderr)
    docker("rm", "-f", "-v", AGENT)
    shutil.rmtree(home)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("image")
    parser.add_argument("--label", required=True)
    parser.add_argument("--runs", type=int, default=3)
    parser.add_argument("--turns", type=int, default=5)
    parser.add_argument("--memory", default="2g")
    parser.add_argument("--port", type=int, default=18742)
    parser.add_argument("--password", default="dev", help="markdown-only has another one: qlawkus-test")
    parser.add_argument("--kind", default="openai")
    parser.add_argument("--dimensions", type=int, default=1024)
    parser.add_argument("--env", action="append", default=[], help="KEY=VALUE for the agent")
    parser.add_argument("--docker", action="append", default=[], help="extra argument of docker run")
    parser.add_argument("--command", action="append", default=[], help="extra argument of the agent")
    split = sys.argv.index("--") if "--" in sys.argv else len(sys.argv)
    options = parser.parse_args(sys.argv[1:split])
    state_options = sys.argv[split + 1:]
    work = pathlib.Path(tempfile.mkdtemp(prefix="growth-", dir=pathlib.Path.home()))
    try:
        subprocess.run([sys.executable, HERE / "generate-state.py", work / "state", "--dimensions",
                        str(options.dimensions), *state_options], check=True)
        for _ in range(options.runs):
            docker("run", "-d", "--name", MODEL, "-p", f"127.0.0.1:{options.port}:8080", "-v", f"{HERE}:/perf:ro",
                   PYTHON_IMAGE, "python3", "/perf/scripted-model.py", "--port", "9999", "--port-file", "/tmp/port",
                   "--dimensions", str(options.dimensions), "--unique-replies")
            try:
                print(json.dumps(run(options, work / "state", work)), flush=True)
            finally:
                docker("rm", "-f", "-v", AGENT, check=False)
                docker("rm", "-f", "-v", MODEL, check=False)
    finally:
        shutil.rmtree(work, ignore_errors=True)


if __name__ == "__main__":
    main()

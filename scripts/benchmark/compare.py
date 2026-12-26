#!/usr/bin/env python3
"""Measures self-hosted agents the same way, one at a time, on this machine.

    scripts/benchmark/compare.py qlawkus openclaw hermes --out results.json
    scripts/benchmark/compare.py --table results.json
    BENCHMARK_API_KEY=... scripts/benchmark/compare.py qlawkus --tasks 3 --provider https://.../v1 --model NAME

Each product runs from its published image with its documented defaults, on an empty volume, against a model on this
machine that answers at once (model.py). So the numbers are the product's own and no provider is called. What had to
differ from the defaults is in products.py and in the results.

Linux with cgroup v2, Docker and python3. Token counts use tiktoken when it is installed, else an estimate, and the
results name which. With --tasks a real model does the tasks of tasks.py instead: the same model for every product,
through this machine, so a product never holds the provider's key. --drop-caches needs passwordless sudo and makes every
start read the image from disk.
"""

import argparse
import datetime
import http.client
import json
import os
import pathlib
import platform
import re
import secrets
import statistics
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

import model
import products
import tasks

MIB = 1024 * 1024
START_SECONDS = 300
TURN_SECONDS = 120
PROBE_IMAGE = "busybox:1.37"
WRONG_REQUEST = {400, 405, 406, 415, 422}
QUESTION = "Good morning! This is message {}."
NOT_YET = (urllib.error.URLError, http.client.HTTPException, ConnectionError, TimeoutError)

ROWS = [
    ("Version", "version", "{}"),
    ("Download", "download_mib", "{:.0f} MiB"),
    ("On disk", "disk_mib", "{:.0f} MiB"),
    ("Documented steps to a first answer", "steps", "{}"),
    ("From the install command to a first answer", "install_s", "{:.1f} s"),
    ("Start to a first answer", "start_to_answer_s", "{:.2f} s"),
    ("Memory after the start", "idle_mib", "{:.0f} MiB"),
    ("Of it, not backed by a file", "idle_own_mib", "{:.0f} MiB"),
    ("Memory after the rest", "rest_mib", "{:.0f} MiB"),
    ("Of it, not backed by a file", "rest_own_mib", "{:.0f} MiB"),
    ("CPU a minute at rest", "rest_cpu_ms_per_minute", "{:.0f} ms"),
    ("Model calls at rest, per hour", "rest_calls_per_hour", "{:.1f}"),
    ("Input tokens at rest, per hour", "rest_tokens_per_hour", "{:.0f}"),
    ("Input tokens of a greeting", "prompt_tokens", "{:.0f}"),
    ("Of them, tool definitions", "tool_tokens", "{:.0f}"),
    ("Tools offered to the model", "tools", "{:.0f}"),
    ("Model calls of a greeting, with those after the reply", "calls_per_turn", "{:.1f}"),
    ("Input tokens of all those calls", "tokens_per_turn", "{:.0f}"),
    ("Time to the first text", "first_text_ms", "{:.0f} ms"),
    ("Memory after the turns", "after_turns_mib", "{:.0f} MiB"),
    ("Of it, not backed by a file", "after_turns_own_mib", "{:.0f} MiB"),
]
TASK_ROWS = [("Version", "version", "{}")] + [(label, name, "{}") for name, (label, _) in tasks.ALL.items()] + [
    ("Model calls, all tasks", "task_calls", "{:.0f}"),
    ("Input tokens, all tasks", "task_tokens", "{:.0f}"),
    ("Output tokens, all tasks", "task_output_tokens", "{:.0f}"),
    ("Time, without the wait for the provider", "task_s", "{:.0f} s"),
    ("Wait for the provider: rate limit and refused calls", "task_waited_s", "{:.0f} s"),
]


class BenchmarkError(RuntimeError):
    pass


def docker(*arguments, check=True):
    done = subprocess.run(["docker", *arguments], capture_output=True, text=True)
    if check and done.returncode:
        raise BenchmarkError(f"docker {arguments[0]} failed: {(done.stderr + done.stdout)[-2000:]}")
    return done.stdout.strip()


class Agent:
    """One product in one container, with an empty volume of its own."""

    memory_pause = 30

    def __init__(self, product, model_port, settings=()):
        self.product = product
        self.name = f"benchmark-{secrets.token_hex(4)}"
        self.replies = []
        self.model_url = f"http://host.docker.internal:{model_port}/v1"
        self.shared = ["--add-host=host.docker.internal:host-gateway", *product.options]
        if product.data_path:
            self.shared += ["-v", f"{self.name}:{product.data_path}"]
        for key, value in product.environment(self.model_url).items():
            self.shared += ["-e", f"{key}={value}"]
        for setting in settings:
            self.shared += ["-e", setting]

    def install(self):
        docker("volume", "create", self.name)
        if self.product.data_owner:
            docker("run", "--rm", "--user=0", "--entrypoint=chown", "-v", f"{self.name}:{self.product.data_path}",
                   self.product.image, self.product.data_owner, self.product.data_path)
        self.product.prepare(lambda command: docker("run", "--rm", *self.shared, self.product.image, *command),
                             self.model_url)
        docker("run", "-d", "--name", self.name, "-p", f"127.0.0.1::{self.product.port}", *self.shared,
               self.product.image, *self.product.command)
        self.wait_ready()
        self.product.sign_in(self)

    def wait_ready(self):
        deadline = time.monotonic() + START_SECONDS
        while True:
            try:
                mapped = docker("port", self.name, str(self.product.port)).splitlines()[0]
                self.base = f"http://{mapped}"
                with urllib.request.urlopen(self.base + self.product.ready_path, timeout=5):
                    return
            except (*NOT_YET, IndexError, BenchmarkError):
                self.fail_when_over(deadline, "did not start")
                time.sleep(0.05)

    def fail_when_over(self, deadline, what):
        running = docker("inspect", "-f", "{{.State.Running}}", self.name, check=False)
        if running != "true" or time.monotonic() > deadline:
            raise BenchmarkError(f"{self.product.name} {what}, running={running}")

    def restart(self, drop_caches):
        docker("stop", "-t", "30", self.name)
        if drop_caches:
            subprocess.run(["sync"], check=True)
            subprocess.run(["sudo", "-n", "tee", "/proc/sys/vm/drop_caches"], input=b"3", check=True,
                           stdout=subprocess.DEVNULL)
        started = time.monotonic()
        docker("start", self.name)
        self.wait_ready()
        ready = time.monotonic() - started
        self.first_answer("Good morning after a restart!")
        return ready, time.monotonic() - started

    def first_answer(self, text):
        """A product may say it is up before it can answer, so the first question is asked until it is answered."""
        deadline = time.monotonic() + START_SECONDS
        while True:
            try:
                return self.ask(text)
            except (*NOT_YET, BenchmarkError) as error:
                if isinstance(error, urllib.error.HTTPError) and error.code in WRONG_REQUEST:
                    raise
                self.fail_when_over(deadline, f"gave no first answer: {explain(error)}")
                time.sleep(0.1)

    def ask(self, text):
        """The reply, the seconds until its first text and when the question was sent and the reply ended."""
        conversation = self.product.new_conversation(self)
        path, headers, payload = self.product.question(text)
        started, first, reply = time.monotonic(), None, []
        with self.send(path, json.dumps({**payload, **conversation}), headers, "application/json",
                       "text/event-stream") as stream:
            for event, data in events(stream):
                if part := self.product.text(event, data):
                    first = first or time.monotonic() - started
                    reply.append(part)
        if not reply:
            raise BenchmarkError(f"{self.product.name} answered with no text")
        self.replies.append({"question": text, "reply": "".join(reply)})
        return "".join(reply), first, started, time.monotonic()

    def send(self, path, body, headers, content_type, accept="application/json"):
        request = urllib.request.Request(self.base + path, body.encode(),
                                         {**headers, "Content-Type": content_type, "Accept": accept})
        return urllib.request.urlopen(request, timeout=TURN_SECONDS)

    def post_json(self, path, payload, headers):
        with self.send(path, json.dumps(payload), headers, "application/json") as response:
            return json.load(response)

    def post_form(self, path, fields):
        with self.send(path, urllib.parse.urlencode(fields), {}, "application/x-www-form-urlencoded",
                       "*/*") as response:
            response.read()

    def file(self, name):
        """The content of a file wherever the product put it, its volume included, or nothing."""
        return docker("exec", "--user=0", self.name, "sh", "-c",
                      f"find / \\( -path /proc -o -path /sys \\) -prune -o -name '{name}' -type f -exec cat {{}} \\; "
                      "-quit 2>/dev/null", check=False)

    def log(self):
        done = subprocess.run(["docker", "logs", self.name], capture_output=True, text=True)
        return done.stdout + done.stderr

    def cgroup(self, file):
        pid = docker("inspect", "-f", "{{.State.Pid}}", self.name)
        path = pathlib.Path(f"/proc/{pid}/cgroup").read_text().strip().split("::", 1)[1]
        return pathlib.Path("/sys/fs/cgroup" + path, file).read_text()

    def memory(self, when):
        return memory(when, self.cgroup("memory.current"), self.cgroup("memory.stat"))

    def cpu_ms(self):
        return int(self.cgroup("cpu.stat").splitlines()[0].split()[1]) / 1000

    def remove(self):
        docker("rm", "-f", "-v", self.name, check=False)
        docker("volume", "rm", "-f", self.name, check=False)


def events(stream):
    """The name and the data of each server-sent event: one space after the colon is not data, and the lines of one
    event are joined."""
    name, data = None, []
    for raw in stream:
        line = raw.decode(errors="replace").rstrip("\r\n")
        field, _, value = line.partition(":")
        value = value.removeprefix(" ")
        if field == "event":
            name = value
        elif field == "data":
            data.append(value)
        elif not line:
            if data:
                yield name, "\n".join(data)
            name, data = None, []
    if data:
        yield name, "\n".join(data)


def memory(when, current, stat):
    """What `docker stats` shows, and the part no file on disk backs. The first also counts the pages of the program
    that this container was the first to read, so it depends on what the machine had in its cache."""
    parts = {name: int(size) for name, size in (line.split() for line in stat.splitlines())}
    return {f"{when}_mib": (int(current) - parts["inactive_file"]) / MIB, f"{when}_own_mib": parts["anon"] / MIB}


def explain(error):
    body = error.read()[:300].decode(errors="replace") if isinstance(error, urllib.error.HTTPError) else ""
    return f"{error} {body}".strip()


def masked(log):
    """The log of a container without the token that would let a reader of the output in."""
    for secret in set(re.findall(r"token[ =:]+([A-Za-z0-9_-]{6,})", log)):
        log = log.replace(secret, "[masked]")
    return log


def stalled(calls):
    """How long the calls stood in line for the rate limit while the provider was answering none of them."""
    edges = []
    for call in calls:
        if "waited_s" in call:
            sent = call["at"] + call["waited_s"]
            edges += [(call["at"], 1, 0), (sent, -1, 1), (sent + call.get("answered_s", 0), 0, -1)]
    total = waiting = answering = 0
    last = None
    for at, waits, answers in sorted(edges):
        if waiting and not answering:
            total += at - last
        waiting, answering, last = waiting + waits, answering + answers, at
    return total


def turn_summary(calls, started, ended):
    chats = [call for call in calls if call["kind"] == "chat"]
    during = [call for call in chats if started <= call["at"] <= ended]
    after = [call for call in chats if call["at"] > ended]
    if not during:
        raise BenchmarkError("the turn never reached the model")
    prompt = max(during, key=lambda call: call["tokens"])
    return {"prompt_tokens": prompt["tokens"], "tools": len(prompt["tools"]),
            "tool_tokens": sum(prompt["tools"].values()), "chat_calls": len(during),
            "chat_calls_after": len(after), "tokens_after": sum(call["tokens"] for call in after),
            "embedding_calls": sum(call["kind"] == "embedding" for call in calls),
            "tokens": sum(call["tokens"] for call in chats)}


def bridge_address():
    """Where containers find this machine. The model listens there alone, so nothing else on the network can use it."""
    return docker("network", "inspect", "bridge", "-f", "{{(index .IPAM.Config 0).Gateway}}")


def check_containers_reach(port):
    """A host firewall may drop what containers send to this machine, which would look like a product that hangs."""
    done = subprocess.run(["docker", "run", "--rm", "--quiet", "--add-host=host.docker.internal:host-gateway",
                           PROBE_IMAGE, "wget", "-q", "-T", "5", "-O", "/dev/null",
                           f"http://host.docker.internal:{port}/v1/models"], capture_output=True, text=True)
    if done.returncode:
        raise BenchmarkError("a container cannot reach the model on this machine. A firewall that drops traffic from "
                             f"the Docker bridge is the usual reason: {done.stderr.strip()[-300:]}")


def image_facts(image):
    machine = {"x86_64": "amd64", "aarch64": "arm64"}[platform.machine()]
    listing = json.loads(docker("manifest", "inspect", "-v", image))
    listing = listing if isinstance(listing, list) else [listing]
    entry = next(e for e in listing if e["Descriptor"].get("platform", {}).get("architecture", machine) == machine)
    manifest = entry.get("OCIManifest") or entry["SchemaV2Manifest"]
    created = docker("create", image)
    try:
        export = subprocess.Popen(["docker", "export", created], stdout=subprocess.PIPE)
        size = 0
        while block := export.stdout.read(MIB):
            size += len(block)
        export.wait()
    finally:
        docker("rm", "-v", created)
    return {"digest": docker("image", "inspect", "-f", "{{index .RepoDigests 0}}", image),
            "download_mib": sum(layer["size"] for layer in manifest["layers"]) / MIB, "disk_mib": size / MIB}


def version_of(image):
    return version(image, docker("image", "inspect", "-f",
                                 '{{index .Config.Labels "org.opencontainers.image.version"}}', image))


def version(image, label):
    name, _, digest = image.partition("@")
    tag = name.rsplit("/", 1)[-1].partition(":")[2]
    return tag if any(c.isdigit() for c in tag) else label or digest[:19] or tag


def rest(agent, server, minutes):
    before, cpu, started = len(server.calls), agent.cpu_ms(), time.monotonic()
    time.sleep(minutes * 60)
    passed = (time.monotonic() - started) / 60
    calls = [call for call in server.calls[before:] if call["kind"] == "chat"]
    return {"rest_minutes": round(passed, 1), **agent.memory("rest"),
            "rest_cpu_ms_per_minute": (agent.cpu_ms() - cpu) / passed,
            "rest_calls_per_hour": len(calls) / passed * 60,
            "rest_tokens_per_hour": sum(call["tokens"] for call in calls) / passed * 60}


def turns(agent, server, options):
    summaries, times = [], []
    for number in range(1, options.turns + 1):
        before = len(server.calls)
        reply, first, started, ended = agent.ask(QUESTION.format(number))
        if model.REPLY.replace(" ", "") not in reply.replace(" ", ""):
            raise BenchmarkError(f"unexpected reply: {reply[:200]!r}")
        times.append(first * 1000)
        time.sleep(options.gap)
        summaries.append(turn_summary(server.calls[before:], started, ended))
    before = len(server.calls)
    time.sleep(options.after)
    late = [call for call in server.calls[before:] if call["kind"] == "chat"]
    typical = {key: statistics.mean(s[key] for s in summaries) for key in summaries[0]}
    offered = max((call["tools"] for call in server.calls if call["kind"] == "chat"), key=len)
    return {"prompt_tokens": typical["prompt_tokens"], "tools": typical["tools"], "tool_tokens": typical["tool_tokens"],
            "tool_sizes": dict(sorted(offered.items(), key=lambda size: -size[1])),
            "tokens_per_turn": typical["tokens"] + sum(call["tokens"] for call in late) / options.turns,
            "calls_per_turn": typical["chat_calls"] + typical["chat_calls_after"] + len(late) / options.turns,
            "first_text_ms": statistics.median(times), "first_text_max_ms": max(times),
            **agent.memory("after_turns"), "turns": summaries}


def count(result, calls):
    result["task_calls"] += len(calls)
    result["task_tokens"] += sum(call["tokens"] for call in calls)
    result["task_output_tokens"] += sum(call.get("output_tokens", 0) for call in calls)


def do_tasks(agent, server, rounds, after):
    """The tasks, and the calls a product still makes on its own in the seconds after the last one."""
    result = {"task_notes": [], "task_calls": 0, "task_tokens": 0, "task_output_tokens": 0, "task_s": 0.0,
              "task_waited_s": 0.0}
    for name, (label, run) in tasks.ALL.items():
        passed = 0
        for number in range(rounds):
            before, started, agent.replies = len(server.calls), time.monotonic(), []
            try:
                ok, note = run(agent), None
            except Exception as error:
                ok, note = False, explain(error)
            calls = [call for call in server.calls[before:] if call["kind"] == "chat"]
            waited = stalled(calls)
            took = time.monotonic() - started - waited
            passed += ok
            count(result, calls)
            result["task_s"] += took
            result["task_waited_s"] += waited
            result["task_notes"].append({"task": name, "ok": ok, "calls": len(calls), "seconds": round(took, 1),
                                         "waited": round(waited, 1),
                                         "refused": sum("error" in call for call in calls), "note": note,
                                         "conversation": agent.replies})
        result[name] = f"{passed} of {rounds}"
    before = len(server.calls)
    time.sleep(after)
    calls = [call for call in server.calls[before:] if call["kind"] == "chat"]
    count(result, calls)
    result["task_calls_after"] = len(calls)
    return result


def measure(product, options):
    upstream = model.Upstream(options.provider, os.environ["BENCHMARK_API_KEY"], options.model,
                              options.per_minute) if options.tasks else None
    server = model.start(upstream, host=bridge_address())
    agent = Agent(product, server.port, options.env)
    result = {"product": product.name, "image": product.image, "source": product.source, "license": product.license,
              "documented": product.documented, "steps": product.steps, "changes": product.changes}
    try:
        check_containers_reach(server.port)
        if options.fresh:
            docker("image", "rm", "-f", product.image, check=False)
        started = time.monotonic()
        docker("pull", "-q", product.image)
        agent.install()
        agent.first_answer("Good morning!")
        result["install_s"] = time.monotonic() - started
        result["version"] = version_of(product.image)
        if options.tasks:
            result.update(do_tasks(agent, server, options.tasks, options.after))
            return result
        result.update(image_facts(product.image))
        starts = [agent.restart(options.drop_caches) for _ in range(options.starts)]
        result["start_to_ready_s"] = statistics.median(ready for ready, _ in starts)
        result["start_to_answer_s"] = statistics.median(answer for _, answer in starts)
        time.sleep(options.settle)
        result.update(agent.memory("idle"))
        result.update(rest(agent, server, options.rest_minutes))
        result.update(turns(agent, server, options))
        return result
    except Exception as error:
        print(f"{product.name}: {explain(error)}\n{masked(agent.log())[-6000:]}", file=sys.stderr)
        return {**result, "error": explain(error)}
    finally:
        agent.remove()
        server.shutdown()
        server.server_close()


def measure_all(report, chosen, measure_one, out):
    """Writes the results after each product, so a run cut short keeps what it had measured."""
    report = {**report, "results": []}
    for product in chosen:
        report["results"].append(measure_one(product))
        if out:
            out.write_text(json.dumps(report, indent=2) + "\n")
    return report


def table(results):
    rows = TASK_ROWS if any("task_calls" in result for result in results) else ROWS
    lines = [f"[cols=\"2{',1' * len(results)}\"]", "|===", "|Measure |" + " |".join(r["product"] for r in results), ""]
    for label, key, form in rows:
        cells = [form.format(result[key]) if result.get(key) is not None else "not measured" for result in results]
        lines.append(f"|{label} |" + " |".join(cells))
    return "\n".join([*lines, "|==="])


def machine():
    cpu = next((line.split(":", 1)[1].strip() for line in pathlib.Path("/proc/cpuinfo").read_text().splitlines()
                if line.startswith("model name")), "unknown")
    memory = int(pathlib.Path("/proc/meminfo").read_text().split()[1]) / MIB
    return {"architecture": platform.machine(), "cpu": cpu, "cores": os.cpu_count(), "memory_gib": round(memory, 1),
            "kernel": platform.release(), "docker": docker("version", "-f", "{{.Server.Version}}")}


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("products", nargs="*", help=", ".join(products.ALL))
    parser.add_argument("--out", type=pathlib.Path, help="write the raw results here")
    parser.add_argument("--table", type=pathlib.Path, nargs="+", help="print the table of these results and stop")
    parser.add_argument("--image", help="measure another image of the first product named")
    parser.add_argument("--env", action="append", default=[], metavar="NAME=VALUE",
                        help="one more setting for the products named, recorded in the results")
    parser.add_argument("--starts", type=int, default=3)
    parser.add_argument("--turns", type=int, default=10)
    parser.add_argument("--gap", type=float, default=10, help="seconds after each reply in which calls belong to it")
    parser.add_argument("--settle", type=float, default=60, help="seconds between the last start and the rest")
    parser.add_argument("--rest-minutes", type=float, default=5)
    parser.add_argument("--fresh", action="store_true", help="remove each image first, so the install includes it")
    parser.add_argument("--drop-caches", action="store_true")
    parser.add_argument("--tasks", type=int, default=0, metavar="ROUNDS", help="do the tasks this many times")
    parser.add_argument("--after", type=float, default=120,
                        help="seconds after the last turn or task in which calls still count")
    parser.add_argument("--provider", help="base URL of the provider, for --tasks")
    parser.add_argument("--model", help="model of that provider")
    parser.add_argument("--per-minute", type=float, default=30, help="most calls a minute to the provider")
    options = parser.parse_args()
    if options.table:
        print(table([result for file in options.table for result in json.loads(file.read_text())["results"]]))
        return
    if not options.products or not set(options.products) <= set(products.ALL):
        parser.error(f"name one or more of: {', '.join(products.ALL)}")
    if options.tasks and not (options.provider and options.model and os.environ.get("BENCHMARK_API_KEY")):
        parser.error("--tasks needs --provider, --model and BENCHMARK_API_KEY")
    chosen = [products.ALL[name]() for name in options.products]
    if options.image:
        chosen[0].image = options.image
    report = {"date": datetime.date.today().isoformat(), "machine": machine(), "tokenizer": model.TOKENIZER,
              "options": {k: v for k, v in vars(options).items() if k not in ("out", "table", "products")}}
    report = measure_all(report, chosen, lambda product: measure(product, options), options.out)
    print(table(report["results"]))
    if any("error" in result for result in report["results"]):
        sys.exit(1)


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""Read the output of "perf script -F comm,tid,time,ip,sym" of a native runner.

Usage: native-stacks.py collapse|build-steps|phases FILE [--hz N]

  collapse     one line per distinct stack and its sample count, the input of a flame graph
  build-steps  CPU milliseconds of the main thread per Quarkus build step that runs at start
  phases       milliseconds from the exec to each phase of the start, and the CPU time spent in it

The symbols of a native image end in a hash of the signature, which is dropped here.
"""
import argparse
import re
from collections import Counter

HASH = re.compile(r"_[0-9A-Za-z]{20,}$")
STEP = re.compile(r"^(.*)\$([A-Za-z_]+)\d*_deploy_\d+$")
HEADER = re.compile(r"^(.+?)\s+(\d+)\s+(\d+\.\d+):")
PHASES = [
    ("process start", None),
    ("native runtime start", re.compile(r"JavaMainWrapper_*run")),
    ("configuration", re.compile(r"^(Quarkus_run|Application_start)$")),
    ("extension start", STEP),
]


def samples(path):
    header, frames = None, []
    with open(path, errors="replace") as lines:
        for line in lines:
            if not line.strip():
                if header:
                    yield (*header, frames[::-1])
                header, frames = None, []
            elif line[0] in " \t":
                parts = line.split(None, 1)
                frames.append(HASH.sub("", parts[1].strip()) if len(parts) > 1 else "[unknown]")
            else:
                match = HEADER.match(line)
                header = (match[1].strip(), int(match[2]), float(match[3])) if match else None
    if header:
        yield (*header, frames[::-1])


def step_name(frame):
    match = STEP.match(frame)
    if not match:
        return None
    owner = match[1].rsplit(".", 1)[-1]
    return f"{owner}.{match[2]}" if owner[:1].isupper() else match[2]


def main_thread(found):
    marker = PHASES[1][1]
    for _, tid, _, frames in found:
        if any(marker.search(frame) for frame in frames):
            return [sample for sample in found if sample[1] == tid]
    raise SystemExit("no sample of the main method: was the image built with -H:-DeleteLocalSymbols?")


def collapse(found):
    stacks = Counter()
    for comm, _, _, frames in found:
        stacks[";".join([comm, *(frame.replace(";", ":") for frame in frames)])] += 1
    for stack, count in stacks.items():
        print(stack, count)


def build_steps(found, hz):
    total = Counter()
    for _, _, _, frames in main_thread(found):
        step = next(filter(None, map(step_name, frames)), "(outside any build step)")
        total[step] += 1
    for step, count in sorted(total.items(), key=lambda item: (-item[1], item[0])):
        print(f"{count * 1000 / hz:.1f} {step}")


def phases(found, hz):
    main = main_thread(found)
    begin, current = found[0][2], 0
    starts, cpu = {0: begin}, Counter()
    for _, _, time, frames in main:
        for index in range(len(PHASES) - 1, current, -1):
            if any(PHASES[index][1].search(frame) for frame in frames):
                current = index
                starts[index] = time
                break
        cpu[current] += 1
    print("from_ms cpu_ms phase")
    for index, (name, _) in enumerate(PHASES):
        if index in starts:
            print(f"{(starts[index] - begin) * 1000:.1f} {cpu[index] * 1000 / hz:.1f} {name}")


parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
parser.add_argument("command", choices=["collapse", "build-steps", "phases"])
parser.add_argument("file")
parser.add_argument("--hz", type=float, default=1000)
args = parser.parse_args()
read = list(samples(args.file))
if not read:
    raise SystemExit(f"no samples in {args.file}")
if args.command == "collapse":
    collapse(read)
elif args.command == "build-steps":
    build_steps(read, args.hz)
else:
    phases(read, args.hz)

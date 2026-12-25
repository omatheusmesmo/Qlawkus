#!/usr/bin/env python3
"""Writes a synthetic Qlawkus state in the on-disk formats of the markdown stores. Standard library only.

Every text is invented, and the vectors are random numbers from a fixed seed, so two runs with the same options
write the same state. The vectors go to the embedding cache with the name of the model that would have
produced them, so the agent boots without calling a provider. One fact in a hundred is close to the vector
scripted-model.py answers with, so a turn recalls facts as a real one does.

Point the agent at the result with -Duser.home=DIR: everything goes under DIR/.qlawkus.
"""

import argparse
import array
import base64
import datetime
import hashlib
import json
import pathlib
import random
import sys

EPOCH = datetime.datetime(2026, 1, 1, tzinfo=datetime.timezone.utc)
POOL = 1 << 18
MAX_TASKS = 100
TOPICS = ["garden", "bicycle", "kitchen", "library", "workshop", "harbor", "orchard", "museum"]


def stamp(minutes=0):
    return (EPOCH + datetime.timedelta(minutes=minutes)).strftime("%Y-%m-%dT%H:%M:%SZ")


def write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


def frontmatter(fields, body):
    head = "".join(f"{key}: {value}\n" for key, value in fields)
    return f"---\n{head}---\n\n{body}\n"


class Vectors:
    """Slices of one pool of numbers, in the base64 of big-endian floats that Jackson writes."""

    def __init__(self, dimensions, seed):
        self.dimensions = dimensions
        self.random = random.Random(seed)
        spread = dimensions ** -0.5
        self.pool = array.array("f", (self.random.gauss(0, spread) for _ in range(POOL)))

    def next(self, close):
        start = self.random.randrange(POOL - self.dimensions)
        numbers = self.pool[start:start + self.dimensions]
        if close:
            numbers[0] = 0.9
        if sys.byteorder == "little":
            numbers.byteswap()
        return '"' + base64.b64encode(numbers.tobytes()).decode() + '"'


def facts_of(options):
    for i in range(options.facts):
        topic = TOPICS[i % len(TOPICS)]
        text = (f"Example fact {i}: the invented owner keeps note number {i} about the {topic}, "
                f"prefers option {i % 7} for it and reviews it every {i % 30 + 1} days.")
        yield text, [("source", "remember-tool"), ("origin", "owner"), ("createdAt", stamp(i))]


def journals_of(options):
    for i in range(options.journals):
        date = (EPOCH - datetime.timedelta(days=i + 1)).date().isoformat()
        text = " ".join(f"On {date} the invented owner worked on the {topic} for {i % 5 + 1} hours."
                        for topic in TOPICS)
        yield date, text


def write_facts(root, options):
    facts = list(facts_of(options))
    for date, text in journals_of(options):
        write(root / "journals" / f"{date}.md", frontmatter(
            [("date", date), ("messageCount", 20), ("createdAt", stamp())], text))
        facts.append((text, [("source", "episodic-consolidator"), ("date", date), ("createdAt", stamp())]))
    if not facts:
        return
    vectors = Vectors(options.dimensions, options.seed)
    folder = root / "facts"
    folder.mkdir(parents=True, exist_ok=True)
    with open(folder / ".embeddings.json", "w", encoding="utf-8") as cache:
        for i, (text, fields) in enumerate(facts):
            fact_id = hashlib.sha256(text.encode()).hexdigest()
            write(folder / f"{fact_id}.md", frontmatter(fields, text))
            cache.write(("{" if i == 0 else ",") + f'"{fact_id}#0":' + vectors.next(i % 100 == 0))
        cache.write("}")
    write(folder / ".embeddings.model", options.embedding_model)


def write_skills(root, options):
    for i in range(options.skills):
        topic = TOPICS[i % len(TOPICS)]
        steps = "\n".join(f"{n}. Check part {n} of the invented {topic} procedure and note the result."
                          for n in range(1, 31))
        write(root / "skills" / f"example-skill-{i:04d}" / "SKILL.md", frontmatter(
            [("name", f"example-skill-{i:04d}"),
             ("description", f'"Example procedure {i} for the {topic}, used when the owner asks about it."')],
            steps))


def write_sessions(root, options):
    for i in range(options.sessions):
        session = f"example-session-{i:05d}"
        write(root / "state" / "sessions" / f"{session}.json", json.dumps({
            "id": session, "kind": "TASK", "status": "ACTIVE", "lifetime": "PERSISTENT", "ttl": None,
            "title": f"Example session {i}", "summary": None, "summaryAt": None, "createdAt": stamp(i),
            "lastActivityAt": stamp(i), "updatedAt": stamp(i), "closedAt": None, "closeReason": None,
            "bindings": []}))
        lines = []
        for n in range(options.messages // 2):
            user = {"contents": [{"text": f"Example question {n}", "type": "TEXT"}], "type": "USER"}
            answer = {"text": f"Example answer {n}", "type": "AI"}
            lines += [f"{stamp(i)}\t{json.dumps(message)}\n" for message in (user, answer)]
        write(root / "working-memory" / f"{session}.jsonl", "".join(lines))


def write_tasks(root, options):
    for i in range(options.tasks):
        task = f"example-task-{i:03d}"
        write(root / "state" / "scheduled-tasks" / f"{task}.json", json.dumps({
            "id": task, "memoryId": "qlawkus-shared", "destination": None, "task": f"Example reminder {i}",
            "cron": f"0 {i % 60} 3 1 1 ?", "oneShot": False, "createdAt": stamp(i), "status": "ACTIVE",
            "crewTemplate": None, "crewValues": {}}))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("home", type=pathlib.Path, help="new home directory to create")
    parser.add_argument("--facts", type=int, default=0)
    parser.add_argument("--journals", type=int, default=0, help="days; each is also a fact, as in the agent")
    parser.add_argument("--skills", type=int, default=0)
    parser.add_argument("--sessions", type=int, default=0)
    parser.add_argument("--messages", type=int, default=40, help="stored messages of each session")
    parser.add_argument("--tasks", type=int, default=0, help=f"scheduled tasks, at most {MAX_TASKS}")
    parser.add_argument("--dimensions", type=int, default=1024)
    parser.add_argument("--embedding-model", default="text-embedding-3-large")
    parser.add_argument("--seed", type=int, default=1)
    options = parser.parse_args()
    if options.tasks > MAX_TASKS:
        parser.error(f"the store reads at most {MAX_TASKS} scheduled tasks")
    root = options.home / ".qlawkus"
    if root.exists():
        parser.error(f"{root} already exists: this script only writes a new state")
    root.mkdir(parents=True)
    write_facts(root, options)
    write_skills(root, options)
    write_sessions(root, options)
    write_tasks(root, options)


if __name__ == "__main__":
    main()

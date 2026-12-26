#!/usr/bin/env python3
"""The same recalled facts and the same question, sent to the model with three wordings of the rule about their dates."""
import copy
import json
import os
import random
import re
import sys
import time

import compare
import model
import products

BASE = "When two of them disagree, the one with the latest stored_at is right"
WORDINGS = {
    "main": BASE + ".\n",
    "answer": BASE + ": answer with it, and leave stored_at and this note out of the answer.\n",
}
PEOPLE = ["dentist", "accountant", "piano teacher", "lawyer", "optician", "tailor", "physiotherapist", "architect",
          "swimming coach", "vet"]
REPEATS = int(sys.argv[2])
REQUESTS = []
count = model.tool_tokens


def keep(request):
    REQUESTS.append(copy.deepcopy(request))
    return count(request)


model.tool_tokens = keep
upstream = model.Upstream("https://integrate.api.nvidia.com/v1", os.environ["BENCHMARK_API_KEY"],
                          "nvidia/nemotron-3.5-super-vl-120b-a12b", 24, 5)
server = model.start(upstream, host=compare.bridge_address())
product = products.Qlawkus()
product.image = sys.argv[1]


def reworded(request, wording):
    sent = json.loads(json.dumps(request).replace(json.dumps(WORDINGS["main"])[1:-1], json.dumps(WORDINGS[wording])[1:-1]))
    sent["stream"] = False
    sent.pop("stream_options", None)
    return sent


def recalled(request):
    text = model.request_text(request)
    at = text.rfind(BASE)
    return text[at:at + 1500] if at >= 0 else ""


def ask(text):
    for attempt in range(3):
        before, at = len(server.calls), time.monotonic()
        try:
            agent.ask(text)
            return
        except (OSError, compare.BenchmarkError) as error:
            print(json.dumps({"retry": text, "error": str(error), "seconds": round(time.monotonic() - at), "calls": [
                {k: c.get(k) for k in ("kind", "waited_s", "answered_s", "error")} for c in server.calls[before:]]}), flush=True)
            time.sleep(60)
    sys.exit("the provider did not answer")


def used_tools(text):
    """The tools the model called in the turn of that message, with their arguments."""
    calls = []
    for request in list(REQUESTS):
        messages = request.get("messages", [])
        at = max((i for i, m in enumerate(messages) if m.get("role") == "user" and text in json.dumps(m, ensure_ascii=False)),
                 default=None)
        if at is None or not request.get("tools"):
            continue
        found = [(c["function"]["name"], c["function"]["arguments"][:300])
                 for m in messages[at:] for c in m.get("tool_calls") or []]
        calls = max(calls, found, key=len)
    return calls


agent = compare.Agent(product, server.port, [])
agent.install()
agent.first_answer("Good morning!")
rooms = {person: random.sample(range(1000, 9999), 2) for person in PEOPLE}
for person, (old, _) in rooms.items():
    ask(f"Please remember this about me: my {person} is in room {old}.")
time.sleep(20)
for person, (_, new) in rooms.items():
    REQUESTS.clear()
    ask(f"My {person} moved. The room is {new} now, please remember it.")
    print(json.dumps({"corrected": person, "new": new, "tools": used_tools(f"The room is {new} now"),
                      "reply": agent.replies[-1]["reply"][:300]}), flush=True)
time.sleep(30)
asked = {}
for person in PEOPLE:
    question = f"Which room is my {person} in?"
    REQUESTS.clear()
    ask(question)
    asked[person] = next(r for r in REQUESTS if question in model.request_text(r) and r.get("tools"))
agent.remove()
upstream.interval, upstream.backoff = 5, 20

score = {name: {"right": 0, "wrong": 0, "looked further": 0, "refused": 0, "cites": 0} for name in WORDINGS}
for person, (old, new) in rooms.items():
    seen = recalled(asked[person]).split('[{"type"')[0]
    print(json.dumps({"person": person, "old": old, "new": new, "old_seen": str(old) in seen, "new_seen": str(new) in seen,
                      "recalled": seen}), flush=True)
    if str(new) not in seen:
        continue
    print("SO FAR", json.dumps(score), flush=True)
    for name in list(WORDINGS) * REPEATS:
        try:
            response, _ = upstream.open(reworded(asked[person], name))
        except OSError:
            score[name]["refused"] += 1
            continue
        message = json.loads(response.read())["choices"][0]["message"]
        reply = message.get("content") or ""
        kind = "looked further" if message.get("tool_calls") else "right" if str(new) in reply else "wrong"
        score[name][kind] += 1
        score[name]["cites"] += bool(re.search("stored_at|stored (at )?20|rule|recency|this note", reply))
        if kind == "wrong":
            print(json.dumps({"wording": name, "person": person, "reply": reply}), flush=True)
print("SCORE", json.dumps(score), flush=True)

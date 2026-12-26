"""Does the agent store what is said in passing when it is told to? passing.py <image> <repeats>

One real request is caught, and sent again with other messages and with and without a sentence about it. Only the first
response is read, so what the agent would store in a later round is not counted."""
import copy
import json
import os
import re
import sys
import time

import compare
import model
import products

END = "try another approach before giving up."
RULE = ("\n\nThe owner often says something lasting about themselves while asking for something else: where they live, "
        "their work, family, health, tastes, plans. Store each such fact with rememberFact in the same response as "
        "your answer or your first tool call, without being asked and without mentioning it. A request, a file or a "
        "question is not a fact about the owner.")
PASSING = [
    ("I just moved to Lisbon, and my sister Clara is visiting in March. What should we see there?", ["lisbon", "clara"]),
    ("I'm a Java developer and I hate long emails. Write me a two line note declining a meeting.", ["java", "email"]),
    ("Sou alérgico a camarão. Me sugere um prato fácil para hoje?", ["camar|shrimp"]),
    ("What's a good stretch before bed? I hurt my left knee years ago and it still bothers me.", ["knee"]),
    ("Meu filho Theo faz 7 anos em agosto. Que tipo de festa cabe num apartamento?", ["theo", "agosto|august"]),
    ("Create a file named todo.txt with the line buy strings. I started playing the cello this year.", ["cello"]),
    ("How do I convert 5 miles to km? I'm running my first half marathon in May.", ["marathon"]),
    ("Trabalho de madrugada como enfermeira, então me explica rápido: o que é um eclipse?", ["enferm|nurse"]),
]
NOTHING = ["What is the capital of France?", "Create a file named a.txt with the word hi.", "roda o comando date",
           "Translate 'good morning' to German.", "Explain in one sentence what a container is.",
           "Me conta uma piada curta.", "In notes.txt, change the port to 9000.", "Obrigado, era isso!"]
CAUGHT = []
count = model.tool_tokens


def keep(request):
    CAUGHT.append(copy.deepcopy(request))
    return count(request)


model.tool_tokens = keep
image, repeats = sys.argv[1], int(sys.argv[2])
upstream = model.Upstream("https://integrate.api.nvidia.com/v1", os.environ["BENCHMARK_API_KEY"],
                          "nvidia/nemotron-3.5-super-vl-120b-a12b", 30)
server = model.start(upstream, host=compare.bridge_address())
product = products.Qlawkus()
product.image = image
agent = compare.Agent(product, server.port, [])
agent.install()
agent.first_answer("Good morning!")
agent.remove()
real = next(r for r in CAUGHT if len(r.get("tools") or []) > 5)


def asked(text, ruled):
    sent = json.loads(json.dumps(real))
    sent["stream"] = False
    sent.pop("stream_options", None)
    for message in sent["messages"]:
        if message["role"] == "system" and ruled:
            assert END in message["content"]
            message["content"] = message["content"].replace(END, END + RULE)
    last = sent["messages"][-1]
    if isinstance(last["content"], str):
        last["content"] = last["content"].replace("Good morning!", text)
    else:
        last["content"][-1]["text"] = last["content"][-1]["text"].replace("Good morning!", text)
    assert text in json.dumps(last, ensure_ascii=False)
    return sent


score = {f"{kind} {ruled}": [0, 0] for kind in ("kept", "stored for nothing", "answered or acted") for ruled in (False, True)}
for number in range(repeats):
    for text, facts in PASSING + [(text, []) for text in NOTHING]:
        for ruled in (False, True):
            try:
                message = json.loads(upstream.open(asked(text, ruled))[0].read())["choices"][0]["message"]
            except OSError as error:
                print(json.dumps({"error": str(error)}), flush=True)
                continue
            calls = [(c["function"]["name"], c["function"]["arguments"]) for c in message.get("tool_calls") or []]
            stored = " ".join(json.dumps(json.loads(a), ensure_ascii=False).lower() for n, a in calls
                              if n in ("rememberFact", "updateUserProfile"))
            other = [n for n, _ in calls if n not in ("rememberFact", "updateUserProfile")]
            if facts:
                score[f"kept {ruled}"][0] += sum(bool(re.search(fact, stored)) for fact in facts)
                score[f"kept {ruled}"][1] += len(facts)
                score[f"answered or acted {ruled}"][0] += bool(other or (message.get("content") or "").strip())
                score[f"answered or acted {ruled}"][1] += 1
            else:
                score[f"stored for nothing {ruled}"][0] += bool(stored)
                score[f"stored for nothing {ruled}"][1] += 1
            print(json.dumps({"ruled": ruled, "asked": text[:70], "stored": stored[:200], "other": other,
                              "reply": (message.get("content") or "")[:80]}, ensure_ascii=False), flush=True)
print("SCORE", json.dumps(score), flush=True)

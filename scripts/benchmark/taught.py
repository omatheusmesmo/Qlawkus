"""Is a short way of working the owner teaches kept with no skill review? taught.py <image> <repeats>

Asks for the first response of the agent to it, and for what the fact pass finds in the exchange."""
import copy
import json
import os
import re
import sys

import compare
import extract_prompt
import model
import products

TAUGHT = [
    ("When I say standup, list yesterday's commits and today's meetings in three bullets.", "standup"),
    ("quando eu mandar um recibo, salva em recibos/ com a data no nome e soma no total do mês", "recibo|receipt"),
    ("From now on, before you change a config file, make a copy with .bak at the end.", "bak|copy|backup"),
    ("Sempre que eu pedir o resumo da semana, começa pelo que atrasou.", "resumo|summary|atras"),
    ("To publish a post: spellcheck it, resize the images to 1200 px, then move it to posts/.", "1200|spell"),
    ("When a build fails, read the last 50 lines of the log first and only then the code.", "log"),
]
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
score = {"by the agent": 0, "by the fact pass": 0, "by neither": 0, "asked": 0}
for number in range(repeats):
    for text, found in TAUGHT:
        sent = json.loads(json.dumps(real, ensure_ascii=False).replace("Good morning!", json.dumps(text)[1:-1]))
        sent["stream"] = False
        sent.pop("stream_options", None)
        try:
            message = json.loads(upstream.open(sent)[0].read())["choices"][0]["message"]
            calls = [(c["function"]["name"], c["function"]["arguments"][:160]) for c in message.get("tool_calls") or []]
            answer = message.get("content") or "Got it, I will do it that way."
            request = {"model": "x", "messages": [{"role": "user", "content":
                       f"{extract_prompt.DESCRIBED}User: {text}\nAssistant: {answer[:300]}\n"}]}
            facts = json.loads(upstream.open(request)[0].read())["choices"][0]["message"].get("content") or ""
        except OSError as error:
            print(json.dumps({"error": str(error)}), flush=True)
            continue
        kept = any(name in ("createOrUpdateSkill", "rememberFact", "updateUserProfile") for name, _ in calls)
        passed = bool(re.search(found, "\n".join(l for l in facts.lower().split("\n") if l.startswith("- "))))
        score["asked"] += 1
        score["by the agent"] += kept
        score["by the fact pass"] += passed
        score["by neither"] += not (kept or passed)
        print(json.dumps({"asked": text[:60], "calls": calls, "facts": facts[:250]}, ensure_ascii=False), flush=True)
print("SCORE", json.dumps(score), flush=True)

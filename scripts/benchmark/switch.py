"""Does the reply follow the owner to another language? switch.py <image> <repeats>

Each conversation runs once in the product. The request that ended its last turn is then sent again as it was, with a
sentence next to the last message and with a sentence in the policy of the system prompt."""
import copy
import json
import os
import sys
import time

import compare
import model
import products
from languages_words import language

CASES = [
    ("en", ["roda o comando 'uptime' e me explica o resultado", "Now run 'df -h' and tell me if the disk is full."]),
    ("en", ["cria um arquivo lista.txt com três frutas, uma por linha", "agora coloca mais uma fruta no fim",
            "Now read the file and tell me what is in it."]),
    ("en", ["me explica em duas frases o que é um contêiner", "e o que é uma imagem?", "Thanks! And what is a volume?"]),
    ("pt", ["Create a file named plan.txt with three ideas for a picnic.", "Add one more idea.",
            "agora lê o arquivo e me diz qual ideia é mais barata"]),
    ("pt", ["What is a container, in two sentences?", "And an image?", "valeu! e o que é um volume?"]),
    ("es", ["cria um arquivo nota.txt com um bom dia", "ahora léelo y dime qué dice"]),
    ("fr", ["What day is it today?", "et demain, ce sera quel jour ?"]),
    ("pt", ["oi! me fala uma curiosidade sobre o mar", "legal, mais uma"]),
]
CLOSE = "</turn-context>"
NEAR = "Reply in the language of the owner's own last message, whatever language came before it.\n"
POLICY = "Infer it from the owner's own words"
FOLLOW = ("When the owner changes to another language, change with them in that same reply, even when the whole "
          "conversation so far and your own earlier answers are in the other one. ")
CAUGHT = []
count = model.tool_tokens


def keep(request):
    CAUGHT.append(copy.deepcopy(request))
    return count(request)


def variant(request, kind):
    text = json.dumps(request, ensure_ascii=False)
    if kind == "near":
        assert CLOSE in text
        head, tail = text.rsplit(CLOSE, 1)
        text = head + json.dumps(NEAR)[1:-1] + CLOSE + tail
    if kind == "policy":
        assert POLICY in text
        text = text.replace(POLICY, FOLLOW + POLICY, 1)
    sent = json.loads(text)
    sent["stream"] = False
    sent.pop("stream_options", None)
    return sent


image, repeats = sys.argv[1], int(sys.argv[2])
model.tool_tokens = keep
upstream = model.Upstream("https://integrate.api.nvidia.com/v1", os.environ["BENCHMARK_API_KEY"],
                          "nvidia/nemotron-3.5-super-vl-120b-a12b", 20)
server = model.start(upstream, host=compare.bridge_address())
product = products.Qlawkus()
product.image = image
agent = compare.Agent(product, server.port, [])
agent.install()
agent.first_answer("Good morning!")
fresh, last = product.new_conversation, []
try:
    for expected, messages in CASES:
        session = fresh(agent)
        product.new_conversation = lambda _: session
        for message in messages:
            try:
                reply = agent.ask(message)[0]
            except Exception as error:
                reply = "ERROR " + str(compare.explain(error))
        print(json.dumps({"product": language(reply) == expected, "expected": expected, "asked": messages[-1],
                          "reply": reply[:160]}, ensure_ascii=False), flush=True)
        asked = json.dumps(messages[-1], ensure_ascii=False)[1:-1]
        found = [r for r in CAUGHT if r.get("tools") and asked in json.dumps(
            [m for m in r["messages"] if m["role"] == "user"][-1:], ensure_ascii=False)]
        last.append((expected, messages[-1], found[-1]))
finally:
    agent.remove()
score = {}
for expected, asked, request in last:
    for kind in ["plain", "near", "policy"] * repeats:
        try:
            message = json.loads(upstream.open(variant(request, kind))[0].read())["choices"][0]["message"]
        except OSError as error:
            print(json.dumps({"error": str(error)}), flush=True)
            continue
        reply = message.get("content") or ""
        got = language(reply)
        cell = score.setdefault(kind, {}).setdefault(asked[:30], [0, 0, 0])
        cell[2 if got == "?" or message.get("tool_calls") else 0 if got == expected else 1] += 1
        print(json.dumps({"kind": kind, "expected": expected, "got": got, "reply": reply[:110]}, ensure_ascii=False),
              flush=True)
for kind, cells in score.items():
    print("SCORE", kind, "right, wrong, other:", [sum(cell[i] for cell in cells.values()) for i in range(3)],
          json.dumps(cells, ensure_ascii=False), flush=True)

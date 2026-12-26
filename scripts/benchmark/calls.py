"""Says what each model call of a task was for: calls.py <image> <task,task> <rounds> [qlawkus|openclaw|hermes]."""
import json
import os
import sys
import time

import compare
import model
import products
import tasks

SEEN = []
plain_chat = model.Handler.chat


def text(message):
    asked = [f"{call['function']['name']}{call['function'].get('arguments', '')[:110]}"
             for call in message.get("tool_calls") or []]
    return f"{message.get('role')}: {' + '.join(asked) or str(message.get('content'))[:150]}".replace("\n", " ")


def chat(self, request):
    before, started = len(self.server.calls), time.monotonic()
    messages = request.get("messages", [])
    entry = {"started": started, "n": len(messages), "tools": len(request.get("tools") or []),
             "system": text(messages[0])[:90] if messages else "", "last": [text(message) for message in messages[-2:]]}
    SEEN.append(entry)
    plain_chat(self, request)
    call = self.server.calls[before]
    entry.update({"in": call["tokens"], "out": call.get("output_tokens"), "waited": call.get("waited_s"),
                  "took": call.get("answered_s"), "error": call.get("error")})


model.Handler.chat = chat
image, names, rounds = sys.argv[1], sys.argv[2].split(","), int(sys.argv[3])
product = products.ALL[sys.argv[4] if len(sys.argv) > 4 else "qlawkus"]()
if image != "-":
    product.image = image
upstream = model.Upstream("https://integrate.api.nvidia.com/v1", os.environ["BENCHMARK_API_KEY"],
                          "nvidia/nemotron-3.5-super-vl-120b-a12b", 30)
server = model.start(upstream, host=compare.bridge_address())
agent = compare.Agent(product, server.port, [])
agent.install()
agent.first_answer("Good morning!")
time.sleep(20)
try:
    for name in names:
        for number in range(rounds):
            SEEN.clear()
            started, agent.replies = time.monotonic(), []
            try:
                ok = tasks.ALL[name][1](agent)
            except Exception as error:
                ok = compare.explain(error)
            print(f"\n=== {name} {number + 1} ok={ok} seconds={time.monotonic() - started:.0f} calls={len(SEEN)}")
            for entry in SEEN:
                print(json.dumps({**entry, "started": round(entry["started"] - started, 1)}, ensure_ascii=False))
            sys.stdout.flush()
finally:
    agent.remove()

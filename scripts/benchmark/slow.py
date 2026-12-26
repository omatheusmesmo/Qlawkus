"""Why do these questions take so long? slow.py <image> <rounds>"""
import json
import os
import sys
import time

import compare
import model
import products

QUESTIONS = ["Wie viel ist 17 mal 23? Erklär es kurz.", "me explica em uma frase o que é um contêiner docker",
             "What is 17 times 23? Explain it briefly.", "What is the capital of France?"]
image, rounds = sys.argv[1], int(sys.argv[2])
plain_count = model.Handler.count_usage


def count_usage(self, line, call):
    if line.strip():
        call.setdefault("first_line", time.monotonic())
        call["lines"], call["last_line"] = call.get("lines", 0) + 1, time.monotonic()
        call["tail"] = (call.get("tail", "") + line.decode(errors="replace"))[-500:]
    plain_count(self, line, call)


model.Handler.count_usage = count_usage
product = products.Qlawkus()
product.image = image
upstream = model.Upstream("https://integrate.api.nvidia.com/v1", os.environ["BENCHMARK_API_KEY"],
                          "nvidia/nemotron-3.5-super-vl-120b-a12b", 30)
server = model.start(upstream, host=compare.bridge_address())
agent = compare.Agent(product, server.port, ["QLAWKUS_REPLY_LANGUAGE_ENABLED=false"])
agent.install()
agent.first_answer("Good morning!")
time.sleep(20)
try:
    for number in range(rounds):
        for question in QUESTIONS:
            before, logged, started = len(server.calls), len(agent.log()), time.monotonic()
            try:
                reply = agent.ask(question)[0]
            except Exception as error:
                reply = compare.explain(error)
            ended = time.monotonic()
            print(f"\n=== {question} seconds={ended - started:.0f} reply={reply[:120]!r}")
            for call in server.calls[before:]:
                print(json.dumps({"at": round(call["at"] - started, 1), "in": call["tokens"],
                                  "out": call.get("output_tokens"), "error": call.get("error"),
                                  "waited": call.get("waited_s"), "took": call.get("answered_s"),
                                  "first_line": round(call.get("first_line", started) - started, 1),
                                  "last_line": round(call.get("last_line", started) - started, 1),
                                  "lines": call.get("lines"), "tail": call.get("tail", "")[-300:]}, ensure_ascii=False))
            if ended - started > 60:
                print("\n".join(line[:300] for line in compare.masked(agent.log()[logged:]).splitlines()[-25:]))
            sys.stdout.flush()
            time.sleep(15)
finally:
    agent.remove()

"""What does the pass after each turn find that the agent had not kept itself? facts.py <image> <rounds>"""
import json
import os
import sys
import time

import compare
import model
import products

MESSAGES = [
    "Remember that my dentist is called Elisa.",
    "My dentist is called Elisa and I'm allergic to peanuts.",
    "I live in Rome.",
    "I just moved to Lisbon, and my sister Clara is visiting in March. What should we see there?",
    "Lembra que eu prefiro reuniões de manhã, e que sexta eu não trabalho.",
    "Anota aí: o aniversário da Bia é 12 de maio. Ah, e ela é vegetariana.",
    "I'm a Java developer, I use Linux, and I hate long emails. Write me a two line note declining a meeting.",
    "Remember my locker code hint is 'first car'. By the way I got a new job at a bakery called Example Bread.",
    "What is the capital of France?",
    "I'm learning to play the cello and my teacher is Ms. Example, on Tuesdays. Remember the day.",
]
LEARNING = "Extract factual information and user preferences"
SEEN = []


def content(message):
    value = message.get("content")
    return value if isinstance(value, str) else json.dumps(value, ensure_ascii=False)


plain_chat, plain_count = model.Handler.chat, model.Handler.count_usage


def chat(self, request):
    self.answered = []
    messages = request.get("messages", [])
    SEEN.append({"messages": messages, "answered": self.answered,
                 "learning": any(LEARNING in content(message) for message in messages)})
    plain_chat(self, request)


def count_usage(self, line, call):
    self.answered.append(line)
    plain_count(self, line, call)


model.Handler.chat, model.Handler.count_usage = chat, count_usage


def learned(entry):
    try:
        return content(json.loads(b"".join(entry["answered"]))["choices"][0]["message"])
    except (ValueError, KeyError, IndexError) as unreadable:
        return f"unreadable: {type(unreadable).__name__}"


image, rounds = sys.argv[1], int(sys.argv[2])
product = products.Qlawkus()
product.image = image
upstream = model.Upstream("https://integrate.api.nvidia.com/v1", os.environ["BENCHMARK_API_KEY"],
                          "nvidia/nemotron-3.5-super-vl-120b-a12b", 30)
server = model.start(upstream, host=compare.bridge_address())
agent = compare.Agent(product, server.port, [])
agent.install()
agent.first_answer("Good morning!")
time.sleep(20)


fresh = product.new_conversation
try:
    for number in range(rounds):
        for message in MESSAGES:
            SEEN.clear()
            session = fresh(agent)
            product.new_conversation = lambda _: session
            try:
                reply = agent.ask(message)[0]
            except Exception as error:
                reply = compare.explain(error)
            time.sleep(25)
            kept = {json.loads(call["function"]["arguments"]).get("fact") for entry in SEEN
                    for item in entry["messages"] for call in item.get("tool_calls") or []
                    if call["function"]["name"] == "rememberFact"}
            print(json.dumps({"asked": message, "kept_by_agent": sorted(kept),
                              "found_after": [learned(entry) for entry in SEEN if entry["learning"]]},
                             ensure_ascii=False), flush=True)
finally:
    agent.remove()

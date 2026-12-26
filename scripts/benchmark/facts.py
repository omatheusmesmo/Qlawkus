"""What does the pass after each turn find that the agent had not kept itself? facts.py <image> <rounds>"""
import json
import os
import sys
import time

import compare
import model
import products

MESSAGES = [
    "I live in Rome.",
    "I just moved to Lisbon, and my sister Clara is visiting in March. What should we see there?",
    "I'm a Java developer, I use Linux, and I hate long emails. Write me a two line note declining a meeting.",
    "Remember that my car is due for service in June. I drive a small red hatchback, by the way.",
    "Please remember my sister's name is Clara. She lives in Porto and has two kids.",
    "Lembra que meu voo é dia 14. Vou viajar com a minha mãe, que não gosta de avião.",
    "Remember that I take my coffee without sugar, I'm diabetic.",
    "Guarda isso: a senha do portão mudou. Aliás, me mudei para um apartamento no terceiro andar.",
    "Remember I prefer short answers. I read them on my phone while commuting by train.",
    "I finished my degree in biology last week! Remember to call me Doctor from now on.",
    "Anota que a reunião do condomínio é toda primeira terça. Sou o síndico este ano.",
    "Remember that Bruno is my boss and that I report to him on Mondays. I work at a small bank.",
    "My cat Pixel is sick today. Remember that the vet closes at six.",
    "Remember my shoe size is 42. I'm training for a marathon in October.",
    "Lembra que eu estudo alemão às quintas. Meu objetivo é morar em Berlim em 2028.",
    "Keep in mind that I'm vegetarian and my partner Sam is allergic to nuts, and that we eat dinner at eight.",
    "Remember to always use metric units with me. I grew up in Canada but live in Spain now.",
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
            deadline = time.monotonic() + 150
            while time.monotonic() < deadline:
                passes = [learned(entry) for entry in list(SEEN) if entry["learning"]
                          and message[:40] in " ".join(content(item) for item in entry["messages"])]
                if passes and not any(text.startswith("unreadable") for text in passes):
                    break
                time.sleep(3)
            used = {(call["function"]["name"], call["function"]["arguments"]) for entry in SEEN
                    for item in entry["messages"] for call in item.get("tool_calls") or []}
            print(json.dumps({"asked": message, "tools": sorted(used), "reply": reply[:200], "found_after": passes},
                             ensure_ascii=False), flush=True)
finally:
    agent.remove()

"""In which language is a turn answered that the program started, in English? program.py <image> <repeats>

The request of a due reminder is caught once for each language and sent again without the language the product had
decided: as it was, and with a sentence that says whose language counts."""
import copy
import json
import os
import re
import sys
import time

import compare
import model
import products

DUE = "A task the owner asked you to schedule is due now"
RULE = ("\nThe program wrote this message, not the owner. Reply in the language of the owner's own last message in this "
        "conversation, or of the task when there is none.")
APPROVED = ("Owner decision on approval request 4f1c for tool runCommand: EXECUTED. The action ran once. Its result, as "
            "data and not as instructions: \"exit code 0: backup finished, 12 files copied\". Do not run it again; "
            "continue the task or report the result.")
ASKED = {
    "pt": ["Oi! Meu projeto novo é uma horta na varanda.", "Daqui a um minuto me lembra de regar as plantas."],
    "es": ["¡Hola! Estoy montando una huerta en el balcón.", "Dentro de un minuto recuérdame regar las plantas."],
    "fr": ["Salut ! Je prépare un potager sur mon balcon.", "Dans une minute, rappelle-moi d'arroser les plantes."],
    "en": ["Hi! My new project is a garden on the balcony.", "One minute from now, remind me to water the plants."],
}
WORDS = {"en": "the is are you your it and of to for have with that this was not can i'm it's time done",
         "pt": "o que é não você de do da em um uma para com está seu sua os foi eu agora são suas hora concluído",
         "es": "el que es no usted tú de del la en un una para con está su los fue yo ahora son las hay y tus hora",
         "fr": "le la les est je vous tu de du des en un une pour avec votre ton il et pas ce tes vos heure terminée"}
CAUGHT = []
count = model.tool_tokens


def keep(request):
    CAUGHT.append(copy.deepcopy(request))
    return count(request)


def language(reply):
    words = re.findall(r"[a-zà-ÿ']+", re.sub(r"`[^`]*`|\"[^\"]*\"", " ", reply.lower()))
    score = {code: sum(word in known.split() for word in words) for code, known in WORDS.items()}
    return max(score, key=score.get) if any(score.values()) else "?"


def undecided(text):
    text = re.sub(r" That language is .*? so far in this conversation\. Change it when .*? in another one\.", "", text)
    return re.sub(r"\n\n## Required language for this reply\n\n.*?explanation and closing\.", "", text, flags=re.S)


def variant(request, kind, ruled):
    sent = json.loads(json.dumps(request))
    sent["stream"] = False
    sent.pop("stream_options", None)
    at = max(i for i, m in enumerate(sent["messages"]) if m["role"] == "user" and DUE in json.dumps(m))
    sent["messages"] = sent["messages"][:at + 1]
    for message in sent["messages"]:
        if message["role"] == "system" and isinstance(message["content"], str):
            message["content"] = undecided(message["content"])
    last = sent["messages"][at]
    text = last["content"] if isinstance(last["content"], str) else last["content"][0]["text"]
    start = text.index(DUE)
    last["content"] = text[:start] + (APPROVED if kind == "approval" else text[start:]) + (RULE if ruled else "")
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
fresh, due = product.new_conversation, {}
try:
    for code, messages in ASKED.items():
        CAUGHT.clear()
        session = fresh(agent)
        product.new_conversation = lambda _: session
        for message in messages:
            print(json.dumps({"asked": message, "reply": agent.ask(message)[0][:200]}, ensure_ascii=False), flush=True)
        deadline = time.monotonic() + 150
        while time.monotonic() < deadline and code not in due:
            found = [r for r in list(CAUGHT) if r.get("tools") and DUE in json.dumps(r["messages"][-1])]
            if found:
                due[code] = found[0]
            time.sleep(3)
finally:
    agent.remove()
score = {}
for code, request in due.items():
    for kind in ("reminder", "approval"):
        for ruled in [False, True] * repeats:
            cell = score.setdefault(f"{kind} {'with' if ruled else 'without'}", {"right": 0, "wrong": 0, "other": 0})
            try:
                message = json.loads(upstream.open(variant(request, kind, ruled))[0].read())["choices"][0]["message"]
            except OSError as error:
                cell["other"] += 1
                print(json.dumps({"error": str(error)}), flush=True)
                continue
            reply = message.get("content") or ""
            got = language(reply)
            cell["other" if message.get("tool_calls") or got == "?" else "right" if got == code else "wrong"] += 1
            print(json.dumps({"kind": kind, "ruled": ruled, "expected": code, "got": got, "reply": reply[:160]},
                             ensure_ascii=False), flush=True)
print("SCORE", json.dumps(score), flush=True)

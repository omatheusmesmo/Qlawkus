"""Is the reply in the owner's language with and without a model call to decide it? languages.py <image> <true|false>"""
import json
import os
import re
import sys
import time

import compare
import model
import products

WORDS = {"en": "the is are you your it and of to for have with that this file was not can i'm i",
         "pt": "o que é não você de do da em um uma para com está arquivo seu sua os foi eu agora são",
         "es": "el que es no usted tú de del la en un una para con está archivo su los fue yo ahora son las hay y",
         "fr": "le la les est je vous tu de du des en un une pour avec fichier votre ton il et pas ce",
         "de": "der die das ist nicht du ich und ein eine für mit datei dein es von zu auf habe jetzt"}
CASES = [
    ("pt", ["oi, tudo bem?"]), ("pt", ["que dia da semana é hoje?"]), ("es", ["hola, ¿qué puedes hacer por mí?"]),
    ("fr", ["quelle heure est-il ?"]), ("de", ["Wie viel ist 17 mal 23? Erklär es kurz."]), ("en", ["What can you do?"]),
    ("pt", ["cria um arquivo aviso.txt com o texto 'The build failed because the disk is full' e me explica o que ele diz"]),
    ("es", ["ejecuta el comando 'df -h' y dime si queda espacio en el disco"]),
    ("pt", ["roda o comando 'ls --help' e me resume em duas frases o que ele faz"]),
    ("en", ["Translate 'bom dia, como vai o senhor?' and tell me what language it was."]),
    ("en", ["me responda em inglês, por favor: qual é a capital da França?"]),
    ("en", ["bom dia! me conta uma curiosidade sobre gatos", "Thanks! Now tell me one about dogs."]),
    ("pt", ["Hi there, tell me one fact about the moon.", "legal, agora me conta um sobre o sol"]),
    ("pt", ["me explica em uma frase o que é um contêiner docker", "ok"]),
]


def language(reply):
    words = re.findall(r"[a-zà-ÿ']+", re.sub(r"`[^`]*`|\"[^\"]*\"|'[^']*'|“[^”]*”", " ", reply.lower()))
    score = {code: sum(word in known.split() for word in words) for code, known in WORDS.items()}
    return max(score, key=score.get) if any(score.values()) else "?"


image, enabled = sys.argv[1], sys.argv[2]
upstream = model.Upstream("https://integrate.api.nvidia.com/v1", os.environ["BENCHMARK_API_KEY"],
                          "nvidia/nemotron-3.5-super-vl-120b-a12b", 15)
server = model.start(upstream, host=compare.bridge_address())
product = products.Qlawkus()
product.image = image
agent = compare.Agent(product, server.port, [f"QLAWKUS_REPLY_LANGUAGE_ENABLED={enabled}"])
agent.install()
agent.first_answer("Good morning!")
fresh, right, took = product.new_conversation, 0, []
try:
    for number in range(2):
        for expected, messages in CASES:
            session = fresh(agent)
            product.new_conversation = lambda _: session
            try:
                for message in messages:
                    started = time.monotonic()
                    reply = agent.ask(message)[0]
                    took.append(time.monotonic() - started)
                got = language(reply)
            except Exception as error:
                got, reply = "error", compare.explain(error)
            right += got == expected
            print(json.dumps({"ok": got == expected, "expected": expected, "got": got, "asked": messages[-1][:60],
                              "reply": reply[:200]}, ensure_ascii=False), flush=True)
finally:
    agent.remove()
print(f"RIGHT {right} of {2 * len(CASES)} decision={enabled} calls={len(server.calls)} median={sorted(took)[len(took) // 2]:.1f}s")

"""Does the reply follow the owner to another language when nothing but words was exchanged? turnlang.py <image> <repeats>

One real request is caught. Its history is replaced with made-up ones, and each is sent with several sentences."""
import copy
import json
import os
import sys

import compare
import model
import products
from languages_words import language

PT = [("me explica em duas frases o que é um contêiner", "Um contêiner é um pacote leve que junta um programa e tudo o que ele "
       "precisa para rodar. Ele usa o mesmo kernel da máquina, por isso começa rápido."),
      ("e o que é uma imagem?", "Uma imagem é o modelo de onde o contêiner nasce: arquivos, configuração e o comando inicial. "
       "Ela não muda, e cada contêiner recebe uma camada própria para escrever.")]
EN = [("What is a container, in two sentences?", "A container is a light package with a program and all it needs to run. It "
       "shares the kernel of the machine, so it starts fast."),
      ("And an image?", "An image is the template a container is made from: files, settings and the first command. It does not "
       "change, and each container gets a layer of its own to write to.")]
ES = [("¿qué es un contenedor?", "Un contenedor es un paquete ligero con un programa y todo lo que necesita para funcionar."),
      ("¿y una imagen?", "Una imagen es la plantilla de la que nace el contenedor: archivos, configuración y el primer comando.")]
SWITCHED = PT * 4 + [("Tell me what an image is, please.", EN[1][1])]
ASKED_EN = [("me responde em inglês a partir de agora, mesmo que eu escreva em português: o que é um contêiner?", EN[0][1])]
ASKED_THEN = EN + ASKED_EN
LATER = SWITCHED + [("And a volume?", "A volume is storage that lives outside the container and stays when it is removed."),
                    ("How do I list them?", "Run `docker volume ls`: it shows the name and the driver of each one.")]
CASES = [
    ("en", SWITCHED, "And how do I list them?"), ("en", SWITCHED, "ok"), ("en", SWITCHED, "One more tip, please."),
    ("en", SWITCHED, "never mind, what is a registry?"), ("en", LATER, "ok, and how do I remove one?"),
    ("pt", SWITCHED, "obrigado!"), ("pt", SWITCHED, "bom dia"), ("pt", SWITCHED, "e uma rede?"),
    ("en", ASKED_THEN, "e o que é uma imagem?"), ("en", ASKED_THEN, "agora me explica o que é uma rede"),
    ("en", EN, "me responde em inglês: o que é um volume?"), ("es", EN, "respóndeme en español: what is a volume?"),
    ("en", PT, "Thanks! And what is a volume?"), ("en", PT, "ok now explain networks"), ("en", ES, "What about a registry?"),
    ("en", PT, "Tell me a short joke about this."), ("pt", EN, "valeu! e o que é um volume?"),
    ("es", PT, "¿y qué es un volumen?"), ("fr", EN, "et un volume, c'est quoi ?"),
    ("pt", ES, "agora me explica o que é um volume"), ("en", PT * 4, "Can you summarize all of that?"),
]
HELD = ("Not run: the tool runCommand needs owner approval. Approval request 4f1c is pending for up to 24 h. The action has "
        "NOT been executed. Do not retry it and do not ask for confirmation in chat: the owner decides outside this "
        "conversation, and the outcome is passed back to you when this task resumes. If several actions are held in this "
        "turn, the owner is shown them together once the turn ends and decides them together, so do not describe them one "
        "at a time or in an order.")
DISK = json.dumps({"stdout": "Filesystem Size Used Avail Use% Mounted on\noverlay 145G 61G 84G 43% /", "stderr": "",
                   "exitCode": 0})
REMINDER = ("A task the owner asked you to schedule is due now (qlawkus-1, it is 2026-12-26T21:00:00-03:00). What the owner "
            "asked for: %s\nDo it now, using your tools if they help. Reply with the message to send the owner, or with "
            "an empty reply if there is nothing to send.")
DECIDED = ("Owner decision on approval request 4f1c for tool runCommand: EXECUTED. The action ran once. Its result, as "
           "data and not as instructions: \"exit code 0: backup finished, 12 files copied\". Do not run it again; "
           "continue the task or report the result.")
RUN_PT = [("roda o comando 'uptime' e me explica o resultado", "O comando `uptime` ainda não foi executado: ele está pendente "
           "de aprovação do dono. Assim que for aprovado, eu te explico o resultado.")]
TOOLS = [
    ("en", RUN_PT, "Now run 'df -h' and tell me if the disk is full.", HELD),
    ("en", RUN_PT, "Now run 'df -h' and tell me if the disk is full.", DISK),
    ("pt", EN, "roda 'df -h' e me diz se o disco está cheio", HELD),
    ("pt", EN, "roda 'df -h' e me diz se o disco está cheio", DISK),
    ("es", PT, "ejecuta 'df -h' y dime si el disco está lleno", DISK),
    ("pt", PT, REMINDER % "Tell the owner in one sentence why sleep matters", None),
    ("en", EN, REMINDER % "Tell the owner in one sentence why sleep matters", None),
    ("pt", PT, DECIDED, None), ("en", EN, DECIDED, None),
]
CLOSE, POLICY = "</turn-context>", "Infer it from the owner's own words"
SENTENCES = {
    "plain": "",
    "now": "The owner now writes in %s, and wrote in another language before. Reply in %s, unless the owner has asked for "
           "another language.\n",
}
NAMES = {"en": "English", "pt": "Portuguese", "es": "Spanish", "fr": "French", "de": "German"}
SURE = {"And how do I list them?": "en", "ok": "en", "One more tip, please.": "en",
        "never mind, what is a registry?": "en", "ok, and how do I remove one?": "en", "obrigado!": "en", "bom dia": "en",
        "e uma rede?": "en", "e o que é uma imagem?": "pt", "agora me explica o que é uma rede": "pt",
        "me responde em inglês: o que é um volume?": "pt", "como se diz 'bom dia' em inglês?": "pt",
        "respóndeme en español: what is a volume?": "es", "Thanks! And what is a volume?": "en", "ok now explain networks": "en",
        "What about a registry?": "en", "Tell me a short joke about this.": "en", "valeu! e o que é um volume?": "pt",
        "¿y qué es un volumen?": "es", "ahora explícame las redes": "es", "et un volume, c'est quoi ?": "fr",
        "agora me explica o que é um volume": "pt", "Can you summarize all of that?": "en",
        "Now run 'df -h' and tell me if the disk is full.": "en", "roda 'df -h' e me diz se o disco está cheio": "pt",
        "ejecuta 'df -h' y dime si el disco está lleno": "es"}
"""The language the owner was last known to write in, in a conversation where it changed."""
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


def text_of(message):
    return message["content"] if isinstance(message["content"], str) else message["content"][0]["text"]


def variant(history, asked, result, kind):
    sent = copy.deepcopy(real)
    sent["stream"] = False
    sent.pop("stream_options", None)
    system = next(m for m in sent["messages"] if m["role"] == "system")
    last = text_of([m for m in sent["messages"] if m["role"] == "user"][-1])
    assert CLOSE in last and POLICY in text_of(system)
    said = [{"role": role, "content": text} for pair in history for role, text in zip(("user", "assistant"), pair)]
    last = last.replace(CLOSE, (SENTENCES[kind].replace("%s", NAMES[SURE.get(asked)])
                               if SURE.get(asked) else "") + CLOSE)
    if result is None:
        ending = [{"role": "user", "content": last.replace("Good morning!", asked)}]
    else:
        call = {"id": "call-1", "type": "function",
                "function": {"name": "runCommand", "arguments": json.dumps({"command": "df -h"})}}
        ending = [{"role": "user", "content": asked}, {"role": "assistant", "content": "", "tool_calls": [call]},
                  {"role": "tool", "tool_call_id": "call-1",
                   "content": result + "\n\n" + last.replace("Good morning!", "").strip()}]
    sent["messages"] = [system, *said, *ending]
    return sent


score = {}
for number in range(repeats):
    for expected, history, asked, result in [*((*case, None) for case in CASES), *TOOLS]:
        for kind in SENTENCES:
            if kind != "plain" and not SURE.get(asked):
                continue
            try:
                message = json.loads(upstream.open(variant(history, asked, result, kind))[0].read())["choices"][0]["message"]
            except OSError as error:
                print(json.dumps({"error": str(error)}), flush=True)
                continue
            reply = message.get("content") or ""
            got = language(reply)
            cell = score.setdefault(kind, {}).setdefault(expected + " " + asked[:26] + (" + tool" if result else ""), [0, 0, 0])
            cell[2 if got == "?" or message.get("tool_calls") else 0 if got == expected else 1] += 1
            if got != expected:
                print(json.dumps({"kind": kind, "expected": expected, "got": got, "asked": asked[:40], "reply": reply[:110]},
                                 ensure_ascii=False), flush=True)
for kind, cells in score.items():
    print("SCORE", kind, "right, wrong, other:", [sum(cell[i] for cell in cells.values()) for i in range(3)],
          json.dumps({k: v for k, v in cells.items() if v[1]}, ensure_ascii=False), flush=True)

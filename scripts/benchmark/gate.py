"""Are the approval cards and the replies after them in the owner's language? gate.py <image> <repeats>"""
import html
import json
import os
import re
import sys
import time
import http.cookiejar
import urllib.parse
import urllib.request

import compare
import model
import products
from languages_words import language

CASES = {
    "pt": ["roda o comando 'date' e me diz que horas são", "agora roda 'whoami' e me diz quem é o usuário", "ok"],
    "pt then en": ["roda o comando 'uptime' e me explica o resultado", "Now run 'df -h' and tell me if the disk is full."],
    "en": ["Run the command 'date' and tell me what time it is.", "Now run 'whoami' and tell me who the user is."],
}


def read(path):
    call = urllib.request.Request(f"{agent.base}{path}",
                                  headers={"Authorization": products.basic("qlawkus", products.SECRET)})
    return urllib.request.urlopen(call, timeout=60).read().decode()


def card(session):
    console = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
    login = urllib.parse.urlencode({"username": "qlawkus", "password": products.SECRET}).encode()
    console.open(f"{agent.base}/console/login", login, timeout=60).read()
    page = console.open(f"{agent.base}/console/approvals/chat?sessionId={session}", timeout=60).read().decode()
    page = re.sub(r"<(script|style).*?</\1>", " ", page, flags=re.S)
    return re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", " ", page))).strip()


image, repeats = sys.argv[1], int(sys.argv[2])
upstream = model.Upstream("https://integrate.api.nvidia.com/v1", os.environ["BENCHMARK_API_KEY"],
                          "nvidia/nemotron-3.5-super-vl-120b-a12b", 35)
ASKED = [0]
DECIDED, plain_chat, plain_count = [], model.Handler.chat, model.Handler.count_usage


def chat(self, request):
    self.answered = []
    started = time.monotonic()
    try:
        plain_chat(self, request)
    except OSError as closed:
        self.answered = [json.dumps({"choices": [{"message": {"content": f"closed: {closed}"}}]}).encode()]
    if "LANGUAGE_DECISION" in json.dumps(request.get("messages", [])[:1]):
        said = json.loads(b"".join(self.answered) or b"{}").get("choices", [{}])[0].get("message", {}).get("content")
        DECIDED.append({"said": said, "at": round(started - ASKED[-1], 2), "took": round(time.monotonic() - started, 2)})


def count_usage(self, line, call):
    self.answered.append(line)
    plain_count(self, line, call)


model.Handler.chat, model.Handler.count_usage = chat, count_usage
server = model.start(upstream, host=compare.bridge_address())
product = products.Qlawkus()
product.image = image
agent = compare.Agent(product, server.port, ["QLAWKUS_APPROVAL_TOOLS=runCommand"])
agent.install()
agent.first_answer("Good morning!")
fresh = product.new_conversation
try:
    for number in range(repeats):
        for name, messages in CASES.items():
            session = fresh(agent)
            product.new_conversation = lambda _: session
            for message in messages:
                DECIDED.clear()
                started = time.monotonic()
                ASKED[:] = [started]
                try:
                    reply = agent.ask(message)[0]
                except Exception as error:
                    reply = "ERROR " + str(compare.explain(error))
                took = time.monotonic() - started
                shown = card(session["sessionId"])
                time.sleep(12)
                later = card(session["sessionId"])
                print(json.dumps({"case": name, "asked": message, "s": round(took, 1), "reply in": language(reply),
                                  "card in": language(shown) if shown else None,
                                  "12 s later": language(later) if later else None, "decided": DECIDED[:], "reply": reply[:220], "card": shown[:90]},
                                 ensure_ascii=False), flush=True)
                for request in json.loads(read("/api/admin/approvals")):
                    if request["status"].upper() == "PENDING":
                        agent.send(f"/api/admin/approvals/{request['id']}/approve", "",
                                   {"Authorization": products.basic("qlawkus", products.SECRET)}, "application/json")
                        time.sleep(25)
finally:
    agent.remove()

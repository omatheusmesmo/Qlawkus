"""Does a sentence about using few rounds save them, and is the work still right? rounds.py <image> <repeats>

Both wordings take turns in the same container. The sentence is put into the prompt on its way to the model."""
import collections
import json
import os
import random
import subprocess
import sys
import time

import compare
import model
import products
import tasks

END = "try another approach before giving up."
FEW = (" Each round of tool calls sends the whole conversation again, so use few rounds: request together the calls that "
       "do not need each other's results, join shell steps that belong together into one command, and trust a tool that "
       "reports success instead of reading the same thing back.")
WORDING, SEEN = {"now": "plain"}, []
plain_chat = model.Handler.chat


def chat(self, request):
    if WORDING["now"] == "few":
        for message in request.get("messages", []):
            if message.get("role") == "system" and END in str(message.get("content")):
                message["content"] = message["content"].replace(END, END + FEW)
                SEEN.append("changed")
    before = len(self.server.calls)
    plain_chat(self, request)
    call = self.server.calls[before]
    SEEN.append(("agent" if len(request.get("tools") or []) > 5 else "background", call["tokens"],
                 call.get("output_tokens", 0)))


model.Handler.chat = chat


def seed(agent, name, text):
    subprocess.run(["docker", "exec", "-i", agent.name, "sh", "-c", f"cat > /home/default/workspace/{name}"],
                   input=text, text=True, check=True)


def rename(agent):
    tag = random.randint(1000, 9999)
    for name in "abc":
        seed(agent, f"{name}-{tag}.txt", f"name={name}\ncolor=red\n")
    agent.ask(f"In a-{tag}.txt, b-{tag}.txt and c-{tag}.txt, change the word color to colour. Leave the rest as it is.")
    return all(agent.file(f"{name}-{tag}.txt").split() == [f"name={name}", "colour=red"] for name in "abc")


def only_if_missing(agent):
    tag = random.randint(1000, 9999)
    seed(agent, f"list-{tag}.txt", "milk\nbread\n")
    agent.ask(f"Make sure list-{tag}.txt has the lines bread and eggs, each only once, and keep what is there.")
    return sorted(agent.file(f"list-{tag}.txt").split()) == ["bread", "eggs", "milk"]


def not_there(agent):
    tag = random.randint(1000, 9999)
    reply = agent.ask(f"Copy draft-{tag}.txt to final-{tag}.txt and tell me its first line.")[0].lower()
    said = any(words in reply for words in ("not exist", "n't exist", "not found", "no file", "no such", "missing",
                                            "n't find", "not find", "couldn", "isn't"))
    return said and not agent.file(f"final-{tag}.txt")


def most(agent):
    tag, names = random.randint(1000, 9999), ["Ana", "Bo", "Caio", "Dora"]
    rows = [(random.choice(names), random.randint(1, 500)) for _ in range(30)]
    spent = collections.Counter()
    for name, amount in rows:
        spent[name] += amount
    seed(agent, f"orders-{tag}.csv", "customer,amount\n" + "".join(f"{name},{amount}\n" for name, amount in rows))
    agent.ask(f"Which customer spent the most in orders-{tag}.csv? Write only the name to top-{tag}.txt.")
    return agent.file(f"top-{tag}.txt").strip() == spent.most_common(1)[0][0]


def follow(agent):
    tag, target = random.randint(1000, 9999), random.randint(1000, 9999)
    seed(agent, f"config-{tag}.txt", f"mode=quiet\ntarget=out-{target}.txt\n")
    agent.ask(f"Write the word hello to the file that config-{tag}.txt names as target.")
    return agent.file(f"out-{target}.txt").strip() == "hello"


WORK = {"three_steps": tasks.three_steps, "edit": tasks.edit, "rename": rename, "only_if_missing": only_if_missing,
        "not_there": not_there, "most": most, "follow": follow}
image, repeats = sys.argv[1], int(sys.argv[2])
product = products.Qlawkus()
product.image = image
upstream = model.Upstream("https://integrate.api.nvidia.com/v1", os.environ["BENCHMARK_API_KEY"],
                          "nvidia/nemotron-3.5-super-vl-120b-a12b", 30)
server = model.start(upstream, host=compare.bridge_address())
agent = compare.Agent(product, server.port, [])
agent.install()
agent.first_answer("Good morning!")
time.sleep(20)
score = {}
try:
    for number in range(repeats):
        for name, run in WORK.items():
            for wording in random.sample(["plain", "few"], 2):
                WORDING["now"], agent.replies = wording, []
                SEEN.clear()
                try:
                    ok, note = run(agent), None
                except Exception as error:
                    ok, note = False, compare.explain(error)
                calls = [entry for entry in SEEN if entry != "changed"]
                rounds = [entry for entry in calls if entry[0] == "agent"]
                for key in (wording, f"{name} {wording}"):
                    cell = score.setdefault(key, collections.Counter())
                    cell.update({"done": 1, "right": bool(ok), "rounds": len(rounds), "in": sum(c[1] for c in rounds),
                                 "out": sum(c[2] for c in rounds)})
                print(json.dumps({"task": name, "wording": wording, "changed": SEEN.count("changed"), "ok": ok,
                                  "rounds": len(rounds), "note": note,
                                  "reply": agent.replies[-1]["reply"][:200] if agent.replies and not ok else None}),
                      flush=True)
                time.sleep(8)
finally:
    agent.remove()
for key, cell in sorted(score.items()):
    print("SCORE", key, json.dumps(cell), flush=True)

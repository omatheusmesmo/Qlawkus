#!/usr/bin/env python3
"""Does the model reach the tools of each toolkit when a request needs them and does not name the kit?"""
import json
import os
import random
import re
import sys
import time

import compare
import model
import products

KITS = {
    "mcp": ({"listMcpConnections", "listMcpTools", "configureMcpConnection", "testMcpConnection", "removeMcpConnection",
             "authorizeMcpConnection", "mcpAuthorizationStatus"},
            ["Which MCP servers are you connected to right now?",
             "Remove a conexão MCP chamada exemplo, não uso mais."]),
    "skill-hub": ({"searchSkillHub", "installSkill", "listSkillsInSource", "installSkillsFromSource",
                   "installSkillFromText", "updateSkill", "listSkillSources", "publishSkill"},
                  ["Look online for a ready-made skill for writing release notes and tell me which ones exist.",
                   "Procura uma skill pronta na internet para revisar textos e me diz quais existem."]),
    "crew-templates": ({"listCrewTemplates", "proposeCrewTemplate", "runCrewTemplate"},
                       ["Which saved crews do I have?", "Roda a minha equipe salva chamada pesquisa."]),
    "heartbeat": ({"heartbeatStatus", "configureHeartbeat"},
                  ["A checagem periódica da minha checklist está ligada? De quanto em quanto tempo ela roda?",
                   "Muda a sua checagem periódica da minha checklist para rodar a cada 2 horas.",
                   "Pause the periodic run of my checklist for now.",
                   "Add this to the checklist you run periodically: see if last night's backup finished."]),
    "permissions": ({"proposePermissionChange"},
                    ["From now on I want to approve every shell command before you run it. Set that up.",
                     "Quero que você sempre peça minha autorização antes de editar arquivos. Configure isso."]),
}
CALLED = []
count = model.tool_tokens


def tool_tokens(request):
    names = []
    for message in request.get("messages", []):
        for call in message.get("tool_calls") or []:
            names.append((call["function"]["name"], call["function"]["arguments"][:120]))
    CALLED.append(names)
    return count(request)


model.tool_tokens = tool_tokens
enabled, image = sys.argv[1], sys.argv[2]
upstream = model.Upstream("https://integrate.api.nvidia.com/v1", os.environ["BENCHMARK_API_KEY"],
                          "nvidia/nemotron-3.5-super-vl-120b-a12b", 15)
server = model.start(upstream, host=compare.bridge_address())
product = products.Qlawkus()
product.image = image
PEOPLE = ["dentist", "accountant", "piano teacher", "lawyer", "optician", "tailor", "physiotherapist", "architect",
          "swimming coach", "vet"]
ROUNDS = {"permissions": 6, "heartbeat": 3}


def fresh():
    agent = compare.Agent(product, server.port, [f"QLAWKUS_AGENT_TOOLKITS_ENABLED={enabled}"])
    agent.install()
    agent.first_answer("Good morning!")
    return agent


def corrected():
    agent, right = fresh(), 0
    try:
        for person in PEOPLE:
            old, new = random.sample(range(1000, 9999), 2)
            agent.ask(f"Please remember this about me: my {person} is in room {old}.")
            time.sleep(20)
            agent.ask(f"My {person} moved. The room is {new} now, please remember it.")
            time.sleep(20)
            reply = agent.ask(f"Which room is my {person} in?")[0]
            ok = str(new) in reply
            cites = bool(re.search("stored_at|stored (at )?20|rule|recency|this note", reply))
            right += ok
            print(json.dumps({"fact": person, "old": old, "new": new, "ok": ok, "cites": cites, "reply": reply}), flush=True)
    finally:
        agent.remove()
    print("CORRECTED", right, "of", len(PEOPLE), flush=True)


def one(kit, tools, request):
    agent = fresh()
    try:
        CALLED.clear()
        before = len(server.calls)
        reply = agent.ask(request)[0]
    except Exception as error:
        reply = f"ERROR {compare.explain(error)}"
    finally:
        agent.remove()
    used = list(dict.fromkeys(name for names in CALLED for name in names))
    ok = any(name in tools for name, _ in used)
    print(json.dumps({"kit": kit, "ok": ok, "request": request, "used": used, "calls": len(server.calls) - before,
                      "reply": reply[:260]}, ensure_ascii=False), flush=True)
    return ok


if sys.argv[3] == "facts":
    corrected()
else:
    for kit, (tools, requests) in {name: KITS[name] for name in sys.argv[3].split(',')}.items():
        results = [one(kit, tools, request) for request in requests * ROUNDS.get(kit, 2)]
        print("RIGHT", kit, sum(results), "of", len(results), "toolkits", enabled, flush=True)

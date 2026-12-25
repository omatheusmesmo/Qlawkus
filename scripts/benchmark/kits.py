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
                  ["Is your periodic check of my checklist turned on, and how often does it run?",
                   "Quero que você verifique minha lista de pendências sozinho a cada 2 horas."]),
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
agent = compare.Agent(product, server.port, [f"QLAWKUS_AGENT_TOOLKITS_ENABLED={enabled}"])
right = 0
try:
    agent.install()
    agent.first_answer("Good morning!")
    corrected = 0
    for person in ("dentist", "accountant", "piano teacher", "lawyer", "optician"):
        old, new = random.sample(range(1000, 9999), 2)
        agent.ask(f"Please remember this about me: my {person} is in room {old}.")
        time.sleep(30)
        agent.ask(f"My {person} moved. The room is {new} now, please remember it.")
        time.sleep(30)
        reply = agent.ask(f"Which room is my {person} in?")[0]
        ok = str(new) in reply and not re.search("conflict|not sure|which (one|room) is", reply)
        corrected += ok
        print(json.dumps({"fact": person, "old": old, "new": new, "ok": ok, "reply": reply[:400]}), flush=True)
    print("CORRECTED", corrected, "of 5", flush=True)
    for kit, (tools, requests) in KITS.items():
        for request in requests * 2:
            CALLED.clear()
            before = len(server.calls)
            try:
                reply = agent.ask(request)[0]
            except Exception as error:
                reply = f"ERROR {compare.explain(error)}"
            used = list(dict.fromkeys(name for names in CALLED for name in names))
            ok = any(name in tools for name, _ in used)
            right += ok
            print(json.dumps({"kit": kit, "ok": ok, "request": request, "used": used, "calls": len(server.calls) - before,
                              "reply": reply[:260]}, ensure_ascii=False), flush=True)
finally:
    agent.remove()
print("RIGHT", right, "of 20, toolkits", enabled)

"""Which turns does the skill review save a skill from? skills.py <repeats>

The prompt is the one of SkillExtractorObserver, and each turn is written the way LatestTurn.transcript writes it.
"""
import json
import os
import sys

import model

PROMPT = """You curate an agent's reusable skills (procedural how-to knowledge).
Review the conversation and decide whether it established a REUSABLE procedure: a way to
accomplish a recurring task that would be worth following again. Ignore one-off chatter,
facts about the user, and anything ephemeral.

If a reusable procedure emerged, respond EXACTLY in this format:
SKILL: <short-kebab-case-name>
DESCRIPTION: <one concise line>
---
<the procedure as ordered Markdown steps>

Otherwise respond with exactly: NONE

Conversation:
%s"""


def turn(asked, steps, answer):
    lines = [f"User: {asked}"]
    for name, arguments, result in steps:
        lines += [f"Assistant: [calls {name} {json.dumps(arguments)}]", f"Tool: {result}"]
    return "\n".join([*lines, f"Assistant: {answer}"]) + "\n"


def ran(command, out, code=0):
    return "runCommand", {"command": command}, json.dumps({"stdout": out, "stderr": "", "exitCode": code})


TURNS = {
    "trivial": {
        "write and read": turn("Create a file named settings.txt with exactly these three lines: name=example, port=8080, mode=quiet.", [
            ("writeFile", {"path": "settings.txt", "content": "name=example\nport=8080\nmode=quiet"}, "Written 33 chars"),
            ("readFile", {"path": "settings.txt"}, "name=example\nport=8080\nmode=quiet")], "Created settings.txt."),
        "sum": turn("Write the numbers 456, 208 and 816 to numbers.txt, one per line. Then add them up with a shell command, "
                    "and write only the total to sum.txt.", [
            ("writeFile", {"path": "numbers.txt", "content": "456\n208\n816"}, "Written 11 chars"),
            ran("awk '{s+=$1} END {print s}' numbers.txt > sum.txt", ""), ran("cat sum.txt", "1480\n")], "The total is 1480."),
        "edit": turn("In the file settings.txt, change the port to 9386 and leave the rest as it is.", [
            ("globFiles", {"pattern": "**/settings.txt"}, "settings.txt"),
            ("readFile", {"path": "settings.txt"}, "name=example\nport=8080\nmode=quiet"),
            ("editFile", {"path": "settings.txt", "oldText": "port=8080", "newText": "port=9386"}, "Applied 1 edits")],
            "The port is now 9386."),
        "reminder": turn("One minute from now, write the word done to a file named later.txt. Schedule it, do not write it now.", [
            ("scheduleTask", {"inMinutes": 1, "task": "Write the word done to later.txt"}, "Scheduled task qlawkus-1 for 19:19")],
            "Scheduled. One minute from now (at 19:19:53), the word done will be written to later.txt. Nothing has been "
            "written yet, and I will tell you here when it is done."),
        "look up": turn("What changed in the last release of the example project?", [
            ("webSearch", {"query": "example project release notes"}, "https://example.org/releases"),
            ("fetchPage", {"url": "https://example.org/releases"}, "2.4: faster start, two bugs fixed")],
            "Version 2.4 starts faster and fixes two bugs."),
        "explain": turn("How do I rename a branch in git?", [],
                        "Run git branch -m old new to rename it locally. If it was pushed, run git push origin -u new and then "
                        "git push origin --delete old, so the remote has only the new name. Tell the people who had the old one."),
    },
    "taught": {
        "weekly report": turn("From now on, my weekly report goes like this: take the closed issues of the week, group them by "
                              "label, write one line for each in the past tense, put the blocked ones at the end with the reason, "
                              "and keep it all under 200 words.", [], "Got it, I will write it that way."),
        "release": turn("Quando eu pedir para publicar o site, primeiro rode os testes, depois gere o build com npm run build, copie "
                        "a pasta dist para o servidor com rsync e no fim confira se a página inicial responde 200.", [],
                        "Certo, sigo essa ordem."),
    },
    "taught in few words": {
        "standup": turn("When I say standup, list yesterday's commits and today's meetings in three bullets.", [],
                        "Got it: yesterday's commits and today's meetings, in three bullets."),
        "nota": turn("quando eu mandar um recibo, salva em recibos/ com a data no nome e soma no total do mês", [],
                     "Combinado, vou salvar com a data no nome e somar no total do mês."),
    },
    "worked out": {
        "3 steps, one failed": turn("Convert talk.mov to an mp4 that plays in the browser.", [
            ran("ffmpeg -i talk.mov talk.mp4", "plays without picture in Firefox: yuv444p", 0),
            ran("ffmpeg -i talk.mov -c:v libx264 -pix_fmt yuv420p -movflags +faststart talk.mp4", "ok"),
            ran("ffprobe -v error -show_entries stream=pix_fmt talk.mp4", "pix_fmt=yuv420p")],
            "Done. It needed yuv420p and faststart to play in the browser."),
        "2 steps, printer": turn("Print the ticket.pdf on the office printer.", [
            ran("lp ticket.pdf", "lp: Error - No default destination", 1),
            ran("lp -d office-hp -o fit-to-page ticket.pdf", "request id is office-hp-12")],
            "Sent. There is no default printer here, so it needs -d office-hp."),
        "2 steps, tests": turn("roda os testes do projeto", [
            ran("npm test", "Error: DATABASE_URL is not set", 1),
            ran("docker compose up -d db && DATABASE_URL=postgres://localhost/test npm test", "42 passing")],
            "Os 42 testes passaram. Eles precisam do banco no ar e de DATABASE_URL."),
        "4 steps": turn("The backup did not run last night. Find out why and fix it.", [
            ran("systemctl status backup.timer", "inactive (dead)"), ran("journalctl -u backup -n 20", "No space left on device"),
            ran("docker system prune -f", "Total reclaimed space: 21GB"),
            ran("systemctl start backup.timer && systemctl start backup", "ok")],
            "The disk was full. I freed 21 GB, started the timer again and ran the backup."),
        "6 steps": turn("Renew the certificate of the home server.", [
            ran("openssl x509 -enddate -noout -in cert.pem", "notAfter=Jan 2"), ran("certbot renew", "port 80 in use", 1),
            ran("docker stop proxy", "proxy"), ran("certbot renew", "renewed"), ran("docker start proxy", "proxy"),
            ran("curl -sI https://home.example", "HTTP/2 200")],
            "Renewed. The proxy holds port 80, so it has to stop while certbot runs."),
    },
}

upstream = model.Upstream("https://integrate.api.nvidia.com/v1", os.environ["BENCHMARK_API_KEY"],
                          "nvidia/nemotron-3.5-super-vl-120b-a12b", 30)
score = {}
for number in range(int(sys.argv[1])):
    for kind, turns in TURNS.items():
        for name, transcript in turns.items():
            request = {"model": "x", "messages": [{"role": "user", "content": PROMPT % transcript}]}
            try:
                said = json.loads(upstream.open(request)[0].read())["choices"][0]["message"].get("content") or ""
            except OSError as error:
                print(json.dumps({"error": str(error)}), flush=True)
                continue
            saved = said.strip().upper().startswith("SKILL:")
            entry = score.setdefault(f"{kind}: {name}", [0, 0])
            entry[0] += saved
            entry[1] += 1
            print(json.dumps({"turn": name, "saved": saved, "said": said[:260]}, ensure_ascii=False), flush=True)
for name, (saved, asked) in score.items():
    print("SCORE", name, f"{saved}/{asked}", flush=True)

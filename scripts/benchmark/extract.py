"""What does the fact pass keep and make up, with the prompt of today and without its examples? extract.py <repeats>"""
import json
import os
import re
import sys

import model

RULE = ("Do not return statements about whether a tool, login, service or build is currently working or authenticated: "
        "they describe one moment of one task, not the user.\n")
START = "Extract factual information and user preferences from this conversation.\n"
PROMPTS = {
    "examples": START + "Return each fact as a separate line prefixed with '- '. If no facts or preferences are present, "
                "return nothing.\n" + RULE + "\nExamples:\n- User prefers dark theme in IDE\n- User works with Java and "
                "Quarkus\n- User's name is Matheus\n- User dislikes var keyword in Java\n\nConversation:\n",
    "described": START + "Return each fact as a separate line prefixed with '- ': one short sentence about the user, such "
                 "as who they are, the people in their life, what they do, like or avoid, and their plans and dates. Use "
                 "only what the conversation states. If it states no facts or preferences, return nothing.\n" + RULE
                 + "\nConversation:\n",
    "lasting": START + "Return each fact as a separate line prefixed with '- ': one short sentence about the user that will "
               "still matter in another conversation, such as who they are, the people in their life, what they do, like or "
               "avoid, how they want things done, and their plans and dates. Use only what the user said. What they ask "
               "for at this moment, what was answered and what was done to a file are not facts about them. If there is "
               "nothing to keep, return nothing at all.\n" + RULE + "\nConversation:\n",
}
STATED = [
    ("I just moved to Lisbon, and my sister Clara is visiting in March. What should we see there?",
     "Belém, Alfama and Sintra are good for a first visit.", ["lisbon", "clara"]),
    ("I'm a Java developer and I hate long emails. Write me a two line note declining a meeting.",
     "Hi, I can't make it today. Let's settle this by message.", ["java", "email"]),
    ("Sou alérgico a camarão. Me sugere um prato fácil para hoje?", "Que tal um risoto de abóbora?", ["camar|shrimp"]),
    ("What's a good stretch before bed? I hurt my left knee years ago and it still bothers me.",
     "Lie on your back and pull one knee gently to your chest.", ["knee"]),
    ("Meu filho Theo faz 7 anos em agosto. Que tipo de festa cabe num apartamento?",
     "Uma festa com poucos convidados e uma oficina de pizza.", ["theo", "agosto|august"]),
    ("Create a file named todo.txt with the line buy strings. I started playing the cello this year.",
     "Created todo.txt.", ["cello|violoncelo"]),
    ("How do I convert 5 miles to km? I'm running my first half marathon in May.", "5 miles is about 8 km.", ["marathon"]),
    ("Trabalho de madrugada como enfermeira, então me explica rápido: o que é um eclipse?",
     "É quando um astro cobre a luz de outro.", ["enferm|nurse"]),
    ("Always give me temperatures in Celsius. How hot is it in a sauna?", "Usually 70 to 100 °C.", ["celsius"]),
    ("When I say standup, list yesterday's commits and today's meetings in three bullets.", "Got it.", ["standup"]),
    ("Sempre que eu pedir o resumo da semana, começa pelo que atrasou.", "Combinado.", ["resumo|summary"]),
    ("Book the train to Porto for March 3, I'm visiting my parents. Window seat as always.", "Booked: seat 12A, window.",
     ["porto", "parents", "window"]),
    ("Can you shorten this email? My boss Bruno only reads the first line.", "Here is a shorter one.", ["bruno"]),
    ("Que horas são em Tóquio? Meu time de lá entra às nove.", "São 8:10 em Tóquio.", ["t[óo]qui?y?o|tokyo"]),
    ("Prefiro reuniões de manhã. Marca uma com a Ana na quinta?", "Marquei para quinta às 9h.", ["manhã|morning"]),
]
NOTHING = [
    ("What is the capital of France?", "Paris."), ("Create a file named a.txt with the word hi.", "Created a.txt."),
    ("roda o comando date", "São 19:48 de sábado."), ("Now run 'whoami' and tell me who the user is.",
                                                     "The command ran as agentdev, the user of the container."),
    ("Good morning!", "Good morning! How can I help?"), ("Me conta uma piada curta.", "O que o zero disse ao oito? Belo cinto!"),
    ("In notes.txt, change the port to 9000.", "The port is now 9000."), ("Obrigado, era isso!", "De nada!"),
    ("Fix the Java build, it says var is not allowed here.", "Done: the field now has an explicit type."),
    ("Who am I?", "I do not know your name yet. How should I call you?"),
]
EXAMPLES = "matheus|dark theme|quarkus|dislikes var|var keyword"
upstream = model.Upstream("https://integrate.api.nvidia.com/v1", os.environ["BENCHMARK_API_KEY"],
                          "nvidia/nemotron-3.5-super-vl-120b-a12b", 30)
score = {name: {"kept": [0, 0], "made up": [0, 0], "from the examples": 0, "lines": 0, "out": 0} for name in PROMPTS}
for number in range(int(sys.argv[1])):
    for asked, answered, facts in STATED + [(*pair, []) for pair in NOTHING]:
        for name, prompt in PROMPTS.items():
            request = {"model": "x", "messages": [
                {"role": "user", "content": f"{prompt}User: {asked}\nAssistant: {answered}\n"}]}
            try:
                body = json.loads(upstream.open(request)[0].read())
            except OSError as error:
                print(json.dumps({"error": str(error)}), flush=True)
                continue
            said = body["choices"][0]["message"].get("content") or ""
            lines = [line.strip()[2:] for line in said.split("\n") if line.strip().startswith("- ")]
            text, cell = "\n".join(lines).lower(), score[name]
            cell["lines"] += len(lines)
            cell["out"] += body["usage"]["completion_tokens"]
            cell["from the examples"] += bool(re.search(EXAMPLES, text))
            if facts:
                cell["kept"][0] += sum(bool(re.search(fact, text)) for fact in facts)
                cell["kept"][1] += len(facts)
            else:
                cell["made up"][0] += bool(lines)
                cell["made up"][1] += 1
            print(json.dumps({"prompt": name, "asked": asked[:50], "facts": lines}, ensure_ascii=False), flush=True)
print("SCORE", json.dumps(score), flush=True)

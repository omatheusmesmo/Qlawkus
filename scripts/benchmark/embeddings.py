#!/usr/bin/env python3
"""Compares embedding models on what the memory asks of them: the right fact for a question, in English and Portuguese."""
import json
import math
import os
import statistics
import time
import urllib.error
import urllib.request

URL = "https://integrate.api.nvidia.com/v1/embeddings"
MODELS = ["nvidia/nemotron-3.5-embed-1b", "nvidia/nemotron-3.5-embed-8b", "nvidia/llama-3.2-nv-embedqa-1b-v1",
          "nvidia/llama-3.2-nemoretriever-1b-vlm-embed-v1", "nvidia/nv-embedqa-mistral-7b-v2", "nvidia/embed-qa-4",
          "snowflake/arctic-embed-l"]
PACE = 12
SHOWN = 5
MIN_SCORE = 0.7
FACTS = [
    ("User's dentist is in room 34 of the Central building.", "Which room is my dentist in?", "Em que sala fica meu dentista?"),
    ("User's accountant is called Marta and answers only by email.", "How do I reach my accountant?", "Como falo com quem cuida da minha contabilidade?"),
    ("User is allergic to peanuts.", "Can I eat this snack with peanut butter?", "Tenho alguma alergia alimentar?"),
    ("User prefers dark mode in every editor.", "What theme should I set in the IDE?", "Que tema eu gosto no editor?"),
    ("User's cat is named Pixel and takes medicine at 8 pm.", "When does the cat need its medicine?", "Que horas o gato toma remédio?"),
    ("User's dog is named Bolt and is walked at 7 am.", "What time do I walk the dog?", "Qual é o nome do meu cachorro?"),
    ("User deploys the shop service with Podman, never with Docker.", "What do I use to deploy the shop?", "Com o que eu subo o serviço da loja?"),
    ("User's staging database runs PostgreSQL 18 on port 5433.", "Which port is the staging database on?", "Qual a porta do banco de homologação?"),
    ("User's production database runs PostgreSQL 17 on port 5432.", "Which version runs in production?", "Qual versão do banco está em produção?"),
    ("User's wedding anniversary is on March 12.", "When is my anniversary?", "Quando é meu aniversário de casamento?"),
    ("User's mother was born on August 3.", "When is my mother's birthday?", "Quando é o aniversário da minha mãe?"),
    ("User does not schedule meetings on Friday afternoon.", "Can we book a call for Friday at 3 pm?", "Posso marcar reunião na sexta à tarde?"),
    ("User is learning Japanese and studies on weekends.", "Which language am I studying?", "Que idioma estou aprendendo?"),
    ("User speaks Portuguese and English fluently.", "Which languages do I speak?", "Quais línguas eu falo bem?"),
    ("User drives an electric car that charges at home overnight.", "Where do I charge the car?", "Onde eu carrego o carro?"),
    ("User flies with a window seat and only hand luggage.", "Which seat should you book for me?", "Que assento prefiro no avião?"),
    ("Usuário prefere respostas curtas, sem listas longas.", "How long should your answers be?", "Como eu gosto das suas respostas?"),
    ("Usuário treina corrida às terças e quintas de manhã.", "On which days do I run?", "Em que dias eu corro?"),
    ("Usuário guarda os backups no disco externo azul.", "Where are my backups?", "Onde estão meus backups?"),
    ("User's internet provider contract ends in October.", "When does my internet contract end?", "Quando vence o contrato da internet?"),
    ("User's gym membership renews in January.", "When does the gym renew?", "Quando renova a academia?"),
    ("User wants unit tests before any implementation.", "Should you write the test or the code first?", "O que vem primeiro, o teste ou o código?"),
    ("User merges pull requests by rebase, never by squash.", "How should this pull request be merged?", "Como devo fazer o merge?"),
    ("User's team meets every Monday at 10 am.", "When is the team meeting?", "Que horas é a reunião do time?"),
]
UNRELATED = ["What is the capital of Mongolia?", "Explain how a volcano erupts.", "Write a haiku about rain.",
             "Quanto é 17 vezes 23?", "Quem pintou a Mona Lisa?", "Como funciona um motor a jato?",
             "Convert 30 miles to kilometers.", "Qual a distância da Terra à Lua?"]
LONG = ("A implantação usa https://git.example.com/infra/deploy.git na branch release/2026.12, com variáveis "
        "QUARKUS_DATASOURCE_JDBC_URL e QLAWKUS_COGNITION_BACKEND; não reinicie às sextas. " * 9)[:1200]
next_at = 0.0


def embed(model, texts, kind):
    global next_at
    for attempt in range(4):
        time.sleep(max(0, next_at - time.monotonic()))
        next_at = time.monotonic() + PACE
        at = time.monotonic()
        call = urllib.request.Request(URL, json.dumps({"model": model, "input": texts, "input_type": kind}).encode(), {
            "Content-Type": "application/json", "Authorization": f"Bearer {os.environ['BENCHMARK_API_KEY']}"})
        try:
            with urllib.request.urlopen(call, timeout=60) as answer:
                data = sorted(json.loads(answer.read())["data"], key=lambda item: item["index"])
                return [item["embedding"] for item in data], time.monotonic() - at
        except urllib.error.HTTPError as refused:
            if refused.code not in (429, 502, 503, 504) or attempt == 3:
                raise RuntimeError(f"{refused.code} {refused.read()[:200].decode(errors='replace')}")
            next_at = time.monotonic() + 30


def score(a, b):
    """The relevance LangChain4j compares with the minimum score."""
    return (sum(x * y for x, y in zip(a, b)) / math.hypot(*a) / math.hypot(*b) + 1) / 2


def judged(facts, questions):
    ranked = [sorted(((score(q, f), i) for i, f in enumerate(facts)), reverse=True) for q in questions]
    out = {}
    for name, part, turn in (("en", ranked[:len(FACTS)], 0), ("pt", ranked[len(FACTS):2 * len(FACTS)], 1)):
        out[name] = {"first": sum(r[0][1] == i for i, r in enumerate(part)),
                     "shown": sum(any(j == i and s >= MIN_SCORE for s, j in r[:SHOWN]) for i, r in enumerate(part)),
                     "right_score": round(statistics.median(next(s for s, j in r if j == i) for i, r in enumerate(part)), 3),
                     "missed": [FACTS[i][turn + 1] for i, r in enumerate(part)
                                if not any(j == i and s >= MIN_SCORE for s, j in r[:SHOWN])]}
    noise = ranked[2 * len(FACTS):]
    out["unrelated_facts_shown"] = round(statistics.mean(sum(s >= MIN_SCORE for s, _ in r[:SHOWN]) for r in noise), 2)
    out["unrelated_best_score"] = round(max(r[0][0] for r in noise), 3)
    return out


questions = [en for _, en, _ in FACTS] + [pt for _, _, pt in FACTS] + UNRELATED
for name in MODELS:
    result = {"model": name, "of": len(FACTS)}
    try:
        facts, _ = embed(name, [fact for fact, _, _ in FACTS], "passage")
        result["dimension"] = len(facts[0])
        as_product, _ = embed(name, questions, "passage")
        result["as_the_product_does"] = judged(facts, as_product)
        as_query, _ = embed(name, questions, "query")
        result["questions_as_query"] = judged(facts, as_query)
        result["seconds_one_text"] = [round(embed(name, [q], "passage")[1], 2) for q in questions[:3]]
        embed(name, [LONG], "passage")
        result["chunk_of_1200"] = "accepted"
    except (RuntimeError, OSError) as error:
        result["error"] = str(error)
    print("MODEL", json.dumps(result, ensure_ascii=False), flush=True)

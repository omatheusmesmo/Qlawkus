"""Which language a text is in, by its small words."""
import re

WORDS = {"en": "the is are you your it and of to for have with that this file was not can i'm i",
         "pt": "o que é não você de do da em um uma para com está arquivo seu sua os foi eu agora são",
         "es": "el que es no usted tú de del la en un una para con está archivo su los fue yo ahora son las hay y",
         "fr": "le la les est je vous tu de du des en un une pour avec fichier votre ton il et pas ce",
         "de": "der die das ist nicht du ich und ein eine für mit datei dein es von zu auf habe jetzt"}


def language(reply):
    words = re.findall(r"[a-zà-ÿ']+", re.sub(r"`[^`]*`|\"[^\"]*\"|'[^']*'|“[^”]*”", " ", reply.lower()))
    score = {code: sum(word in known.split() for word in words) for code, known in WORDS.items()}
    return max(score, key=score.get) if any(score.values()) else "?"

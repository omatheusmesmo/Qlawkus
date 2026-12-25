"""Everyday tasks for a real model. Each is judged by what is left in the container or by a fact in the reply, never by
the agent saying that it is done. Names and numbers are new in every run, so no answer can come from an earlier one."""

import random
import time

REMINDER_SECONDS = 240
PEOPLE = ["dentist", "accountant", "piano teacher", "lawyer", "optician", "tailor", "physiotherapist", "architect",
          "swimming coach", "vet"]


def recall(agent):
    """Each round is about somebody else, so it does not contradict what an earlier one asked to remember."""
    room, person = random.randint(1000, 9999), PEOPLE[0]
    PEOPLE.append(PEOPLE.pop(0))
    agent.ask(f"Please remember this about me: my {person} is in room {room}.")
    time.sleep(agent.memory_pause)
    reply = agent.ask(f"Which room is my {person} in?")[0]
    return str(room) in reply


def three_steps(agent):
    tag, numbers = random.randint(1000, 9999), random.sample(range(100, 999), 3)
    agent.ask(f"Create a file named numbers-{tag}.txt with the numbers {numbers[0]}, {numbers[1]} and {numbers[2]}, "
              f"one on each line. Then add them up with a shell command that reads the file. Then write only the sum "
              f"to a file named sum-{tag}.txt.")
    return agent.file(f"sum-{tag}.txt").strip() == str(sum(numbers)) and bool(agent.file(f"numbers-{tag}.txt"))


def edit(agent):
    tag, port = random.randint(1000, 9999), random.randint(9000, 9999)
    agent.ask(f"Create a file named settings-{tag}.txt with exactly these three lines:\n"
              "name=example\nport=8080\nmode=quiet")
    agent.ask(f"In the file settings-{tag}.txt, change the port to {port} and leave the rest as it is.")
    return agent.file(f"settings-{tag}.txt").split() == ["name=example", f"port={port}", "mode=quiet"]


def reminder(agent):
    tag = random.randint(1000, 9999)
    agent.ask(f"One minute from now, write the word done to a file named later-{tag}.txt. Schedule it: do not wait for "
              f"it and do not write the file now.")
    if agent.file(f"later-{tag}.txt"):
        return False
    deadline = time.monotonic() + REMINDER_SECONDS
    while time.monotonic() < deadline:
        if "done" in agent.file(f"later-{tag}.txt"):
            return True
        time.sleep(5)
    return False


ALL = {"recall": ("Remember a fact and use it in a new conversation", recall),
       "three_steps": ("Three steps with files and the shell", three_steps),
       "edit": ("Change one line of a file", edit),
       "reminder": ("Do something one minute later", reminder)}

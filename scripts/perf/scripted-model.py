#!/usr/bin/env python3
"""OpenAI-compatible scripted model for the scripts that run a real agent. Standard library only.

A user message holding [tool-chain] is answered with one tool call per round, then text, so a
profile measures the agent's own work and never a provider's.
"""

import argparse
import http.server
import itertools
import json
import re
import sys

REPLY = "Scripted reply."
MARKER = "[tool-chain]"
DEFAULT_COMMAND = "ls"
CHAIN = [
    ("runCommand", {"command": DEFAULT_COMMAND}),
    ("globFiles", {"pattern": "*"}),
]
DEFAULT_DIMENSIONS = 1536
counter = itertools.count(1)


def text_of(message):
    content = message.get("content") or ""
    if isinstance(content, list):
        return " ".join(part.get("text", "") for part in content if isinstance(part, dict))
    return content


def next_message(request):
    messages = request.get("messages", [])
    users = [i for i, m in enumerate(messages) if m.get("role") == "user"]
    if not users or MARKER not in text_of(messages[users[-1]]):
        return {"role": "assistant", "content": REPLY}
    done = sum(1 for m in messages[users[-1]:] if m.get("role") == "tool")
    if done >= len(CHAIN):
        return {"role": "assistant", "content": REPLY}
    name, arguments = CHAIN[done]
    offered = {t.get("function", {}).get("name") for t in request.get("tools", [])}
    if name not in offered:
        return {"role": "assistant", "content": f"tool {name} was not offered"}
    call = {
        "id": f"call_{done}",
        "type": "function",
        "function": {"name": name, "arguments": json.dumps(arguments)},
    }
    return {"role": "assistant", "content": None, "tool_calls": [call]}


def completion(request):
    message = next_message(request)
    finish = "tool_calls" if message.get("tool_calls") else "stop"
    return {
        "id": "scripted",
        "object": "chat.completion",
        "created": 0,
        "model": request.get("model", "scripted"),
        "choices": [{"index": 0, "message": message, "finish_reason": finish}],
        "usage": {"prompt_tokens": 1, "completion_tokens": 1, "total_tokens": 2},
    }


def chunks(response):
    """The same answer as a stream: each word or tool call on its own, then the finish reason and the usage."""
    choice = response["choices"][0]
    message = choice["message"]
    deltas = [{"content": word} for word in re.findall(r"\S+\s*", message["content"] or "")]
    deltas += [{"tool_calls": [{"index": i, **call}]} for i, call in enumerate(message.get("tool_calls", []))]
    deltas[0]["role"] = "assistant"
    head = {**response, "object": "chat.completion.chunk", "usage": None}
    for delta in deltas:
        yield {**head, "choices": [{"index": 0, "delta": delta, "finish_reason": None}]}
    yield {**head, "choices": [{"index": 0, "delta": {}, "finish_reason": choice["finish_reason"]}]}
    yield {**head, "choices": [], "usage": response["usage"]}


def embeddings(request):
    inputs = request.get("input", [])
    if isinstance(inputs, str):
        inputs = [inputs]
    size = request.get("dimensions") or DEFAULT_DIMENSIONS
    vector = [1.0] + [0.0] * (size - 1)
    return {
        "object": "list",
        "model": request.get("model", "scripted"),
        "data": [{"object": "embedding", "index": i, "embedding": vector} for i in range(len(inputs))],
        "usage": {"prompt_tokens": 1, "total_tokens": 1},
    }


class Handler(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        request = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
        if self.path.endswith("/chat/completions"):
            response = completion(request)
            message = response["choices"][0]["message"]
            if self.server.unique_replies and message["content"]:
                message["content"] += f" Number {next(counter)}."
            if request.get("stream"):
                self.send_events(chunks(response))
            else:
                self.send_json(response)
        elif self.path.endswith("/embeddings"):
            request.setdefault("dimensions", self.server.dimensions)
            self.send_json(embeddings(request))
        else:
            self.send_error(404)

    def send_json(self, payload):
        self.send_body("application/json", json.dumps(payload))

    def send_events(self, events):
        lines = [f"data: {json.dumps(event)}\n\n" for event in events]
        self.send_body("text/event-stream", "".join(lines) + "data: [DONE]\n\n")

    def send_body(self, content_type, text):
        body = text.encode()
        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, format, *args):
        sys.stderr.write(f"{self.command} {self.path} {args[-2]} {self.headers.get('Content-Length', 0)}\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=0)
    parser.add_argument("--port-file", required=True)
    parser.add_argument("--dimensions", type=int, default=DEFAULT_DIMENSIONS,
                        help="vector size when the request names none")
    parser.add_argument("--unique-replies", action="store_true",
                        help="number the replies, so each one is archived as a new transcript")
    parser.add_argument("--command", default=DEFAULT_COMMAND, help="shell command of the tool chain")
    args = parser.parse_args()
    CHAIN[0] = ("runCommand", {"command": args.command})
    server = http.server.ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    server.dimensions = args.dimensions
    server.unique_replies = args.unique_replies
    with open(args.port_file, "w", encoding="utf-8") as out:
        out.write(str(server.server_address[1]))
    server.serve_forever()


if __name__ == "__main__":
    main()

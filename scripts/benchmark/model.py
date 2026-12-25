"""The model every product of the benchmark talks to. It records each call, so tokens and calls are counted the same
way whatever a product reports about itself.

It answers at once with the replies of ../perf/scripted-model.py, or forwards to a real provider. When it forwards, the
provider's key stays here: a product only ever holds a made-up one.
"""

import http.server
import importlib.util
import json
import math
import pathlib
import re
import threading
import time
import urllib.error
import urllib.request
import zlib

SCRIPT = pathlib.Path(__file__).resolve().parent.parent / "perf" / "scripted-model.py"
spec = importlib.util.spec_from_file_location("scripted_model", SCRIPT)
scripted = importlib.util.module_from_spec(spec)
spec.loader.exec_module(scripted)

REPLY = scripted.REPLY
MODEL = "benchmark-model"
RETRIED = {429, 500, 502, 503, 504}
ATTEMPTS = 6

try:
    import tiktoken
    TOKENIZER = "tiktoken o200k_base"
    encoding = tiktoken.get_encoding("o200k_base")
except ImportError:
    TOKENIZER = "estimate, 4 characters a token"
    encoding = None


def count_tokens(text):
    return len(encoding.encode(text, disallowed_special=())) if encoding else -(-len(text) // 4)


def words_vector(text, size):
    """A vector that is close for texts with the same words. The same for every product, and good enough to tell a
    question about a stored sentence from the others, without a second provider in the comparison."""
    vector = [0.0] * size
    for word in re.findall(r"\w+", text.lower()):
        vector[zlib.crc32(word.encode()) % size] += 1.0
    length = math.sqrt(sum(value * value for value in vector)) or 1.0
    return [value / length for value in vector]


def words_embeddings(request):
    inputs = request.get("input", [])
    inputs = [inputs] if isinstance(inputs, str) else inputs
    size = request.get("dimensions") or scripted.DEFAULT_DIMENSIONS
    return {"object": "list", "model": request.get("model", MODEL), "usage": {"prompt_tokens": 1, "total_tokens": 1},
            "data": [{"object": "embedding", "index": index, "embedding": words_vector(str(text), size)}
                     for index, text in enumerate(inputs)]}


def tool_tokens(request):
    return {tool.get("function", tool).get("name", "?"): count_tokens(json.dumps(tool, ensure_ascii=False))
            for tool in request.get("tools") or []}


def request_text(request):
    parts = []
    for message in request.get("messages", []):
        parts += [message.get("role", ""), scripted.text_of(message)]
        if message.get("tool_calls"):
            parts.append(json.dumps(message["tool_calls"], ensure_ascii=False))
    if request.get("tools"):
        parts.append(json.dumps(request["tools"], ensure_ascii=False))
    return "\n".join(parts)


class Upstream:
    """A real provider, called no more often than its rate limit allows."""

    def __init__(self, url, key, model, per_minute=30, backoff=5):
        self.url, self.key, self.model = url.rstrip("/"), key, model
        self.interval, self.backoff = 60 / per_minute, backoff
        self.lock, self.next_at = threading.Lock(), 0.0

    def wait_turn(self):
        with self.lock:
            now = time.monotonic()
            at = max(now, self.next_at)
            self.next_at = at + self.interval
        time.sleep(at - now)

    def open(self, request):
        payload = {**request, "model": self.model}
        if payload.get("stream"):
            payload["stream_options"] = {"include_usage": True}
        for attempt in range(1, ATTEMPTS + 1):
            self.wait_turn()
            sent = time.monotonic()
            try:
                call = urllib.request.Request(f"{self.url}/chat/completions", json.dumps(payload).encode(), {
                    "Content-Type": "application/json", "Authorization": f"Bearer {self.key}"})
                return urllib.request.urlopen(call, timeout=300), sent
            except urllib.error.HTTPError as refused:
                if refused.code not in RETRIED or attempt == ATTEMPTS:
                    raise
                time.sleep(self.backoff * attempt)


class Handler(http.server.BaseHTTPRequestHandler):

    def do_GET(self):
        if self.path.rstrip("/").endswith("/models"):
            self.answer("application/json", json.dumps({"object": "list", "data": [
                {"id": MODEL, "object": "model", "created": 0, "owned_by": "benchmark"}]}))
        else:
            self.send_error(404)

    def do_POST(self):
        request = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
        if self.path.endswith("/chat/completions"):
            self.chat(request)
        elif self.path.endswith("/embeddings"):
            text = json.dumps(request.get("input", ""), ensure_ascii=False)
            self.server.record({"kind": "embedding", "text": text, "tokens": count_tokens(text)})
            vectors = words_embeddings if self.server.upstream else scripted.embeddings
            self.answer("application/json", json.dumps(vectors(request)))
        else:
            self.server.record({"kind": f"unknown {self.path}", "text": "", "tokens": 0})
            self.send_error(404)

    def chat(self, request):
        text = request_text(request)
        call = self.server.record({"kind": "chat", "text": text, "tokens": count_tokens(text),
                                   "messages": len(request.get("messages", [])),
                                   "tools": tool_tokens(request)})
        if self.server.upstream:
            self.forward(request, call)
            return
        response = scripted.completion(request)
        if request.get("stream"):
            events = "".join(f"data: {json.dumps(event)}\n\n" for event in scripted.chunks(response))
            self.answer("text/event-stream", events + "data: [DONE]\n\n")
        else:
            self.answer("application/json", json.dumps(response))

    def forward(self, request, call):
        arrived = time.monotonic()
        try:
            response, sent = self.server.upstream.open(request)
        except urllib.error.HTTPError as refused:
            call["error"] = refused.code
            self.send_error(refused.code)
            return
        call["waited_s"] = round(sent - arrived, 3)
        with response:
            self.send_response(200)
            self.send_header("Content-Type", response.headers.get("Content-Type", "application/json"))
            self.send_header("Connection", "close")
            self.end_headers()
            for line in response:
                self.wfile.write(line)
                self.wfile.flush()
                self.count_usage(line, call)
        call["answered_s"] = round(time.monotonic() - sent, 3)
        self.close_connection = True

    def count_usage(self, line, call):
        body = line.decode(errors="replace").strip().removeprefix("data:").strip()
        try:
            usage = json.loads(body).get("usage") if body.startswith("{") else None
        except ValueError:
            return
        if usage:
            call["tokens"], call["output_tokens"] = usage["prompt_tokens"], usage["completion_tokens"]

    def answer(self, content_type, text):
        body = text.encode()
        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


class Server(http.server.ThreadingHTTPServer):
    daemon_threads = True

    def __init__(self, address, upstream):
        super().__init__(address, Handler)
        self.upstream, self.calls, self.lock = upstream, [], threading.Lock()
        self.port = self.server_address[1]

    def record(self, call):
        call["at"] = time.monotonic()
        with self.lock:
            self.calls.append(call)
        return call


def start(upstream=None, host="127.0.0.1"):
    server = Server((host, 0), upstream)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server

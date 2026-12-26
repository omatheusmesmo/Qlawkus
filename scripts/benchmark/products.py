"""How each product is started, asked and read. Every difference from its documented default is in `changes`."""

import base64
import json
import re
import secrets
import time

from model import MODEL

SECRET = secrets.token_urlsafe(24)
KEY = "sk-benchmark-not-a-real-key"
OPENAI_STREAM = "data:"


class Product:
    name = image = source = license = documented = ""
    port = 0
    ready_path = "/"
    data_path = None
    data_owner = None
    command = []
    options = []
    steps = 0
    changes = []

    def environment(self, model_url):
        return {}

    def prepare(self, run, model_url):
        """Runs what the documentation asks for before the first start. `run` starts a throwaway container."""

    def sign_in(self, agent):
        """Whatever a first start needs before the first question."""

    def question(self, text):
        """Path, headers and body of a streamed question in a conversation of its own."""
        raise NotImplementedError

    def text(self, event, data):
        """The text one event of the answer holds."""
        choices = json.loads(data).get("choices") if data.lstrip().startswith("{") else None
        return (choices[0].get("delta", {}).get("content") or "") if choices else ""


class Qlawkus(Product):
    name = "Qlawkus"
    image = "ghcr.io/omatheusmesmo/qlawkus:latest-native"
    source = "https://github.com/omatheusmesmo/Qlawkus"
    license = "Apache-2.0"
    documented = "https://qlawkus.omatheusmesmo.dev/quickstart/"
    port = 8080
    ready_path = "/q/health/live"
    data_path = "/home/default"
    steps = 3
    changes = ["The provider comes from environment variables, the documented alternative to the setup wizard."]

    def environment(self, model_url):
        return {"LLM_KIND": "openai", "LLM_API_KEY": KEY, "LLM_BASE_URL": model_url,
                "LLM_EMBEDDING_BASE_URL": model_url, "LLM_CHAT_MODEL": MODEL}

    def sign_in(self, agent):
        deadline = time.monotonic() + 60
        while not (token := re.search(r"setup token ([A-Za-z0-9_-]+)", agent.log())):
            if time.monotonic() > deadline:
                raise RuntimeError("no setup token in the log")
            time.sleep(0.2)
        agent.post_form("/console/first-run", {"token": token.group(1), "password": SECRET, "confirm": SECRET})

    def question(self, text):
        return "/api/chat", {"Authorization": basic("qlawkus", SECRET)}, {"message": text}

    def new_conversation(self, agent):
        headers = {"Authorization": basic("qlawkus", SECRET)}
        return {"sessionId": agent.post_json("/api/sessions", {}, headers)["id"]}

    def text(self, event, data):
        return data if event is None else ""


class OpenClaw(Product):
    name = "OpenClaw"
    image = "ghcr.io/openclaw/openclaw:2026.12.20"
    source = "https://github.com/openclaw/openclaw"
    license = "MIT"
    documented = "https://docs.openclaw.ai/install/docker"
    port = 18789
    ready_path = "/healthz"
    data_path = "/home/node/.openclaw"
    data_owner = "1000:1000"
    options = ["--init", "--cap-drop=NET_RAW", "--cap-drop=NET_ADMIN", "--security-opt=no-new-privileges:true"]
    command = ["node", "dist/index.js", "gateway", "--bind", "lan", "--port", "18789"]
    steps = 4
    changes = ["The OpenAI-compatible endpoint is turned on: it is off by default and the benchmark asks through it."]

    def environment(self, model_url):
        return {"HOME": "/home/node", "OPENCLAW_HOME": "/home/node", "OPENCLAW_STATE_DIR": "/home/node/.openclaw",
                "OPENCLAW_CONFIG_PATH": "/home/node/.openclaw/openclaw.json",
                "OPENCLAW_WORKSPACE_DIR": "/home/node/.openclaw/workspace",
                "OPENCLAW_GATEWAY_TOKEN": SECRET, "CUSTOM_API_KEY": KEY, "TZ": "UTC"}

    def prepare(self, run, model_url):
        run(["node", "dist/index.js", "onboard", "--non-interactive", "--accept-risk", "--skip-health",
             "--mode", "local", "--auth-choice", "custom-api-key", "--custom-base-url", model_url,
             "--custom-model-id", MODEL, "--custom-compatibility", "openai", "--secret-input-mode", "ref",
             "--gateway-auth", "token", "--gateway-token-ref-env", "OPENCLAW_GATEWAY_TOKEN",
             "--skip-channels", "--no-install-daemon"])
        run(["node", "dist/index.js", "config", "set", "gateway.http.endpoints.chatCompletions.enabled", "true"])

    def question(self, text):
        return "/v1/chat/completions", {"Authorization": f"Bearer {SECRET}"}, chat("openclaw", text)

    def new_conversation(self, agent):
        return {"user": secrets.token_hex(8)}


class Hermes(Product):
    name = "Hermes Agent"
    image = "nousresearch/hermes-agent:v1.1.1"
    source = "https://github.com/NousResearch/hermes-agent"
    license = "MIT"
    documented = "https://hermesagent.com/docs/user-guide/docker"
    port = 8642
    ready_path = "/health"
    data_path = "/opt/data"
    command = ["gateway", "run"]
    steps = 3
    changes = ["The API server is turned on: it is off by default and the benchmark asks through it."]

    def environment(self, model_url):
        return {"API_SERVER_ENABLED": "true", "API_SERVER_HOST": "0.0.0.0", "API_SERVER_KEY": SECRET}

    def prepare(self, run, model_url):
        for name, value in {"model.provider": "custom", "model.default": MODEL, "model.base_url": model_url,
                            "model.api_key": KEY}.items():
            run(["config", "set", name, value])

    def question(self, text):
        return "/v1/chat/completions", {"Authorization": f"Bearer {SECRET}"}, chat("hermes-agent", text)

    def new_conversation(self, agent):
        return {}


class OpenWebUi(Product):
    name = "Open WebUI"
    image = "ghcr.io/open-webui/open-webui:v0.14.3"
    source = "https://github.com/open-webui/open-webui"
    license = "Open WebUI License"
    documented = "https://docs.openwebui.com/getting-started/quick-start/"
    port = 8080
    ready_path = "/health"
    data_path = "/app/backend/data"
    steps = 2
    changes = ["The provider comes from environment variables, the documented alternative to the settings page."]
    token = None
    entered = 0.0

    def environment(self, model_url):
        return {"OPENAI_API_BASE_URL": model_url, "OPENAI_API_KEY": KEY}

    def sign_in(self, agent):
        account = {"name": "Benchmark", "email": "benchmark@example.com", "password": SECRET}
        self.enter(agent, "signup", account)

    def new_conversation(self, agent):
        """The sign-in expires within minutes, and signing in for every question would meet the rate limit."""
        if time.monotonic() - self.entered > 300:
            self.enter(agent, "signin", {"email": "benchmark@example.com", "password": SECRET})
        return {}

    def enter(self, agent, how, account):
        self.token = agent.post_json(f"/api/v1/auths/{how}", account, {})["token"]
        self.entered = time.monotonic()

    def question(self, text):
        return "/api/chat/completions", {"Authorization": f"Bearer {self.token}"}, chat(MODEL, text)


def chat(model, text):
    return {"model": model, "stream": True, "messages": [{"role": "user", "content": text}]}


def basic(user, password):
    return "Basic " + base64.b64encode(f"{user}:{password}".encode()).decode()


ALL = {"qlawkus": Qlawkus, "openclaw": OpenClaw, "hermes": Hermes, "open-webui": OpenWebUi}

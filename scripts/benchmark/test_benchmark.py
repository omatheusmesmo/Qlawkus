#!/usr/bin/env python3
"""Tests of the benchmark's own parts. They need no container and no provider: scripts/benchmark/test_benchmark.py"""

import http.server
import json
import pathlib
import re
import tempfile
import threading
import types
import unittest
import unittest.mock
import urllib.error
import urllib.request

import compare
import model
import products
import tasks


def post(url, payload, key="given-to-the-product"):
    request = urllib.request.Request(url, json.dumps(payload).encode(),
                                     {"Content-Type": "application/json", "Authorization": f"Bearer {key}"})
    with urllib.request.urlopen(request, timeout=10) as response:
        return response.read().decode()


class Provider(http.server.BaseHTTPRequestHandler):
    """A provider that refuses the first call for its rate limit, then answers."""

    def do_POST(self):
        self.server.seen.append((self.path, self.headers["Authorization"],
                                 json.loads(self.rfile.read(int(self.headers["Content-Length"])))))
        refused = len(self.server.seen) == 1
        body = b"{}" if refused else json.dumps({
            "choices": [{"index": 0, "message": {"role": "assistant", "content": "ok"}, "finish_reason": "stop"}],
            "usage": {"prompt_tokens": 7, "completion_tokens": 3, "total_tokens": 10}}).encode()
        self.send_response(429 if refused else 200)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


class ScriptedModelTest(unittest.TestCase):

    def setUp(self):
        self.model = model.start()
        self.addCleanup(self.model.server_close)
        self.addCleanup(self.model.shutdown)
        self.url = f"http://127.0.0.1:{self.model.port}/v1"

    def test_a_chat_call_is_answered_and_recorded(self):
        payload = {"model": "m", "messages": [{"role": "user", "content": "Hi"}],
                   "tools": [{"type": "function", "function": {"name": "look", "description": "Looks around"}}]}
        answer = json.loads(post(f"{self.url}/chat/completions", payload))
        self.assertEqual(model.REPLY, answer["choices"][0]["message"]["content"])
        call = self.model.calls[0]
        self.assertEqual(("chat", 1, ["look"]), (call["kind"], call["messages"], list(call["tools"])))
        self.assertGreater(call["tokens"], call["tools"]["look"])

    def test_a_streamed_answer_ends_as_the_protocol_says(self):
        text = post(f"{self.url}/chat/completions", {"stream": True, "messages": [{"role": "user", "content": "Hi"}]})
        self.assertTrue(text.endswith("data: [DONE]\n\n"))

    def test_an_embedding_is_recorded_apart_from_chat(self):
        post(f"{self.url}/embeddings", {"input": "Hi"})
        self.assertEqual(["embedding"], [call["kind"] for call in self.model.calls])

    def test_the_models_are_listed(self):
        with urllib.request.urlopen(f"{self.url}/models", timeout=10) as response:
            self.assertEqual(model.MODEL, json.load(response)["data"][0]["id"])


class ForwardingModelTest(unittest.TestCase):

    def setUp(self):
        self.provider = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Provider)
        self.provider.seen = []
        threading.Thread(target=self.provider.serve_forever, daemon=True).start()
        self.addCleanup(self.provider.server_close)
        self.addCleanup(self.provider.shutdown)
        self.model = model.start(model.Upstream(f"http://127.0.0.1:{self.provider.server_address[1]}/v1",
                                                "the-real-key", "the-real-model", per_minute=6000, backoff=0.01))
        self.addCleanup(self.model.server_close)
        self.addCleanup(self.model.shutdown)
        self.answer = post(f"http://127.0.0.1:{self.model.port}/v1/chat/completions",
                           {"model": "anything", "messages": [{"role": "user", "content": "Hi"}]})

    def test_the_provider_gets_the_real_key_and_model(self):
        path, key, payload = self.provider.seen[-1]
        self.assertEqual(("/v1/chat/completions", "Bearer the-real-key", "the-real-model"),
                         (path, key, payload["model"]))

    def test_a_rate_limit_is_retried_and_counted_as_one_call(self):
        self.assertEqual(2, len(self.provider.seen))
        self.assertEqual("ok", json.loads(self.answer)["choices"][0]["message"]["content"])
        self.assertEqual(1, len(self.model.calls))

    def test_the_tokens_are_the_ones_the_provider_counted(self):
        self.assertEqual((7, 3), (self.model.calls[0]["tokens"], self.model.calls[0]["output_tokens"]))

    def test_the_wait_for_the_provider_is_recorded(self):
        self.assertGreater(self.model.calls[0]["waited_s"], 0)

    def test_the_real_key_is_in_no_record(self):
        self.assertNotIn("the-real-key", json.dumps(self.model.calls))


class TasksTest(unittest.TestCase):

    class Agent:
        memory_pause = 0

        def __init__(self, replies, files):
            self.replies, self.files, self.asked = replies, files, []

        def ask(self, text):
            self.asked.append(text)
            return (self.replies(text, self.asked), 0, 0, 0)

        def file(self, name):
            return self.files(name, self.asked)

    def test_a_claim_without_the_file_does_not_pass(self):
        agent = self.Agent(lambda text, asked: "Done! The sum is in the file.", lambda name, asked: "")
        self.assertFalse(tasks.three_steps(agent))

    def test_the_right_sum_passes_and_a_wrong_one_does_not(self):
        def total(asked):
            return sum(int(n) for n in re.findall(r"\b\d{3}\b", asked[0]))
        right = self.Agent(lambda *_: "ok", lambda name, asked: str(total(asked)))
        wrong = self.Agent(lambda *_: "ok", lambda name, asked: str(total(asked) + 1))
        self.assertTrue(tasks.three_steps(right))
        self.assertFalse(tasks.three_steps(wrong))

    def test_a_reminder_done_at_once_does_not_pass(self):
        self.assertFalse(tasks.reminder(self.Agent(lambda *_: "ok", lambda *_: "done")))

    def test_a_remembered_fact_has_to_be_in_the_later_reply(self):
        self.assertTrue(tasks.recall(self.Agent(lambda text, asked: asked[0], lambda *_: "")))
        self.assertFalse(tasks.recall(self.Agent(lambda *_: "I do not know.", lambda *_: "")))

    def test_no_two_rounds_give_different_rooms_for_the_same_person(self):
        agent = self.Agent(lambda text, asked: asked[-2] if len(asked) % 2 == 0 else "ok", lambda *_: "")
        self.assertTrue(all(tasks.recall(agent) for _ in range(5)))
        self.assertEqual(5, len(set(agent.asked[1::2])))

    def test_similar_texts_have_closer_vectors_than_unrelated_ones(self):
        room, same, other = (model.words_vector(text, 256) for text in
                             ("my dentist is in room 12", "which room is my dentist in", "buy bread and milk today"))
        self.assertGreater(sum(a * b for a, b in zip(room, same)), sum(a * b for a, b in zip(room, other)))


class SummaryTest(unittest.TestCase):

    def test_the_largest_call_of_a_turn_is_its_prompt_and_what_follows_the_reply_is_background(self):
        calls = [{"kind": "chat", "text": "a title for: ping-1", "at": 2.5, "tokens": 40, "tools": {}},
                 {"kind": "chat", "text": "system ... ping-1", "at": 1.0, "tokens": 900, "tools": {"a": 300, "b": 200}},
                 {"kind": "embedding", "text": "ping-1", "at": 0.9, "tokens": 5}]
        summary = compare.turn_summary(calls, started=0.5, ended=2.0)
        self.assertEqual({"prompt_tokens": 900, "chat_calls": 1, "chat_calls_after": 1, "tokens_after": 40,
                          "embedding_calls": 1, "tokens": 940, "tools": 2, "tool_tokens": 500}, summary)

    def test_a_turn_that_never_reached_the_model_is_an_error(self):
        with self.assertRaises(compare.BenchmarkError):
            compare.turn_summary([], started=0.5, ended=2.0)

    def test_time_counts_as_waiting_only_while_no_call_is_being_answered(self):
        calls = [{"at": 10.0, "waited_s": 4.0, "answered_s": 1.0},
                 {"at": 11.0, "waited_s": 5.0, "answered_s": 2.0},
                 {"at": 30.0}]
        self.assertAlmostEqual(5.0, compare.stalled(calls))

    def test_what_a_product_still_does_after_its_last_task_is_counted(self):
        calls = []
        chat = {"kind": "chat", "tokens": 10, "at": 1.0, "waited_s": 4.0, "answered_s": 1.0, "output_tokens": 2}

        def task(_):
            calls.append(chat)
            return True

        with unittest.mock.patch.dict(tasks.ALL, {"recall": ("Recall", task)}, clear=True), \
                unittest.mock.patch.object(compare.time, "sleep", lambda _: calls.append({**chat, "at": 9.0})):
            result = compare.do_tasks(types.SimpleNamespace(replies=[]), types.SimpleNamespace(calls=calls), 1, 60)

        self.assertEqual((2, 20, 4, 4.0), (result["task_calls"], result["task_tokens"], result["task_output_tokens"],
                                           result["task_waited_s"]))
        self.assertEqual([1, 1], [len(result["task_notes"]), result["task_calls_after"]])

    def test_work_put_off_until_after_the_last_greeting_is_spread_over_the_greetings(self):
        calls = []

        def ask(_):
            calls.append({"kind": "chat", "tokens": 10, "at": 1.0, "tools": {}})
            return compare.model.REPLY, 0.1, 0.0, 2.0

        def sleep(seconds):
            if seconds == 120:
                calls.append({"kind": "chat", "tokens": 30, "at": 9.0, "tools": {}})

        options = types.SimpleNamespace(turns=2, gap=10, after=120)
        with unittest.mock.patch.object(compare.time, "sleep", sleep):
            result = compare.turns(types.SimpleNamespace(ask=ask, memory=lambda _: {}), types.SimpleNamespace(calls=calls),
                                   options)

        self.assertEqual((1.5, 25), (result["calls_per_turn"], result["tokens_per_turn"]))

    def test_a_stream_is_read_as_the_standard_says(self):
        stream = [b"event: note\n", b"data: one\n", b"\n", b"data:Done.\n", b"data:- first\n", b"\n",
                  b"data:  two words\r\n", b"\r\n", b": a comment\n", b"\n", b"data: cut short\n"]
        self.assertEqual([("note", "one"), (None, "Done.\n- first"), (None, " two words"), (None, "cut short")],
                         list(compare.events(stream)))

    def test_a_secret_in_a_log_is_not_printed(self):
        log = "setup token abc_DEF-123, or open http://localhost:8080/console?token=abc_DEF-123 now"
        self.assertNotIn("abc_DEF-123", compare.masked(log))
        self.assertIn("setup token", compare.masked(log))

    def test_memory_leaves_out_the_cache_the_kernel_can_drop_and_tells_the_products_own_apart(self):
        stat = f"anon {60 * compare.MIB}\nfile {300 * compare.MIB}\ninactive_file {150 * compare.MIB}\n"
        self.assertEqual({"idle_mib": 230.0, "idle_own_mib": 60.0},
                         compare.memory("idle", str(380 * compare.MIB), stat))

    def test_the_version_is_the_tag_when_it_has_one_and_else_what_the_image_says(self):
        self.assertEqual("v1.1.1", compare.version("nousresearch/hermes-agent:v1.1.1", "other"))
        self.assertEqual("0.11.3", compare.version("ghcr.io/omatheusmesmo/qlawkus:latest-native", "0.11.3"))
        self.assertEqual("0.11.3", compare.version("ghcr.io/omatheusmesmo/qlawkus@sha256:" + "a1" * 32, "0.11.3"))
        self.assertEqual("sha256:a1a1a1a1a1a1", compare.version("localhost:5000/qlawkus@sha256:" + "a1" * 32, ""))

    def test_what_is_measured_is_on_disk_before_the_next_product_starts(self):
        with tempfile.TemporaryDirectory() as directory:
            out, seen = pathlib.Path(directory, "results.json"), []

            def measure(product):
                seen.append([r["product"] for r in json.loads(out.read_text())["results"]] if out.exists() else [])
                return {"product": product}

            report = compare.measure_all({"date": "2026-01-01"}, ["One", "Two"], measure, out)
            self.assertEqual([[], ["One"]], seen)
            self.assertEqual(report, json.loads(out.read_text()))
            self.assertEqual(["One", "Two"], [r["product"] for r in report["results"]])

    def test_the_table_has_a_column_for_each_product_and_says_when_a_measure_is_missing(self):
        table = compare.table([{"product": "One", "version": "1", "download_mib": 10.0},
                               {"product": "Two", "version": "2"}])
        self.assertIn("|Measure |One |Two", table)
        self.assertIn("|Download |10 MiB |not measured", table)


if __name__ == "__main__":
    unittest.main()

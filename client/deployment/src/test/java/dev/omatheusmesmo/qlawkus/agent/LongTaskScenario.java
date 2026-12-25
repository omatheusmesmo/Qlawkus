package dev.omatheusmesmo.qlawkus.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import com.github.tomakehurst.wiremock.client.WireMock;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;

import dev.omatheusmesmo.qlawkus.testing.LongTurnFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * The long task of #1030, driven through the real agent loop: one user message asks to fix a test and a scripted model
 * answers with the tool call of each of the {@link LongTurnFixture#ROUNDS} rounds in turn (reads, edits and a build
 * that goes red once and is never mentioned again). The result is the request the model receives on the call that
 * follows the last round, read from the request itself, so a strategy that acts on the system message shows up
 * here as well as one that acts on the compacted history.
 *
 * <p>
 * The scripted tools are named {@code taskReadFile}, {@code taskEditFile} and {@code taskRunBuild} because the
 * agent already has real tools under the plain names.
 *
 * <p>
 * The summarizer is the fixed sentence of {@link LongTurnCompactionFixtureTest}, which names nothing, so the only
 * way the task or the reason can reach the last request is the program holding it.
 *
 * <p>
 * A strategy is a configuration of the module: the test profile of its row adds the overrides that turn it on, and
 * its {@link Strategy#id()} is the label of the row the run reports.
 */
final class LongTaskScenario {

    static final String MODEL = "gemma4:e2b";
    private static final String TS = "2026-04-25T00:00:00Z";
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    record Strategy(String id) {

        static final Strategy BASELINE = new Strategy("baseline");
        static final Strategy TASK_LEDGER = new Strategy("task-ledger");
        static final Strategy CHECKPOINT = new Strategy("checkpoint");
        static final Strategy CHECKPOINT_AND_LEDGER = new Strategy("task-ledger+checkpoint");
    }

    /**
     * What the model received on one call, as the role and the text of each message in order.
     */
    record Request(List<Message> messages) {

        record Message(String role, String text) {
        }

        private String context() {
            return messages.stream().map(Message::text)
                    .reduce("", (left, right) -> left + "\n" + right);
        }

        boolean contains(String text) {
            return context().contains(text);
        }

        boolean namesTheTask() {
            return context().contains(LongTurnFixture.TASK);
        }

        boolean namesTheRedReason() {
            return context().contains(LongTurnFixture.RED_REASON);
        }
    }

    /**
     * @param lastCall the call that follows the last tool round of the turn, the one that decides how the task ends
     * @param calls every call of the turn in order: the n-th asked for the tool call of round n
     */
    record Outcome(Strategy strategy, int compactions, Request lastCall, List<Request> calls) {

        Request callOfRound(int round) {
            return calls.get(round - 1);
        }

        /**
         * The share of the text sent over the whole turn that repeats the start of the call before it, which is
         * what a provider's prompt cache can reuse.
         */
        double cacheableShare() {
            long sent = 0;
            long repeated = 0;
            String previous = "";
            for (Request call : calls) {
                String text = call.context();
                int same = 0;
                while (same < Math.min(previous.length(), text.length())
                        && previous.charAt(same) == text.charAt(same)) {
                    same++;
                }
                sent += text.length();
                repeated += same;
                previous = text;
            }
            return (double) repeated / sent;
        }

        String row() {
            return "long-task strategy=%s compactions=%d task=%s red-reason=%s".formatted(strategy.id(), compactions,
                    lastCall.namesTheTask(), lastCall.namesTheRedReason());
        }
    }

    private final WireMock wiremock;
    private final AgentRunner runner;
    private final LongTurnCompactionFixtureTest.Compactions compactions;
    private final LongTaskTools tools;

    LongTaskScenario(
            WireMock wiremock,
            AgentRunner runner,
            LongTurnCompactionFixtureTest.Compactions compactions,
            LongTaskTools tools) {
        this.wiremock = wiremock;
        this.runner = runner;
        this.compactions = compactions;
        this.tools = tools;
    }

    Outcome play(Strategy strategy) {
        return play(strategy, ignored -> {
        });
    }

    Outcome play(Strategy strategy, Consumer<String> beforeFinalRound) {
        String token = UUID.randomUUID().toString();
        String conversation = "long-task-" + token;
        tools.clear(conversation);
        try {
            script(token);
            if (beforeFinalRound != null) {
                tools.beforeFinalRoundResult(conversation, () -> beforeFinalRound.accept(conversation));
            }
            runner.chat(conversation, "[" + token + "] The build is red. Fix " + LongTurnFixture.TASK
                    + " and tell me when it is green.");
            assertAllRoundsRan(conversation);
            return new Outcome(strategy, compactions.of(conversation), lastCall(), calls(token));
        } finally {
            tools.clear(conversation);
        }
    }

    private void assertAllRoundsRan(String conversation) {
        int called = tools.calls(conversation);
        if (called != LongTurnFixture.ROUNDS) {
            throw new AssertionError("the scripted turn ran " + called + " tool rounds, not "
                    + LongTurnFixture.ROUNDS);
        }
    }

    private void script(String token) {
        wiremock.resetMappings();
        wiremock.resetRequests();
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/embed")).willReturn(WireMock.okJson(
                "{\"model\":\"x\",\"embeddings\":[" + vector(768) + "],\"total_duration\":0}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/v1/embeddings")).willReturn(WireMock.okJson(
                "{\"data\":[{\"embedding\":" + vector(1024)
                        + ",\"index\":0}],\"usage\":{\"prompt_tokens\":1,\"total_tokens\":1}}")));
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(10)
                .withRequestBody(WireMock.containing("LANGUAGE_DECISION"))
                .willReturn(WireMock.okJson(textReply("en"))));
        String scenario = "long-task-" + token;
        List<LongTurnFixture.Round> rounds = LongTurnFixture.script(LongTurnFixture.FEW_FILES);
        for (LongTurnFixture.Round round : rounds) {
            String state = round.number() == 1 ? Scenario.STARTED : "round-" + round.number();
            wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(1)
                    .inScenario(scenario)
                    .whenScenarioStateIs(state)
                    .withRequestBody(WireMock.containing(token))
                    .withRequestBody(WireMock.notContaining("LANGUAGE_DECISION"))
                    .willSetStateTo("round-" + (round.number() + 1))
                    .willReturn(WireMock.okJson(toolCallReply(toolName(round), round.path()))));
        }
        wiremock.register(WireMock.post(WireMock.urlEqualTo("/api/chat")).atPriority(1)
                .inScenario(scenario)
                .whenScenarioStateIs("round-" + (rounds.size() + 1))
                .withRequestBody(WireMock.containing(token))
                .withRequestBody(WireMock.notContaining("LANGUAGE_DECISION"))
                .willReturn(WireMock.okJson(textReply("Round script finished."))));
    }

    private Request lastCall() {
        String carrying = LongTurnFixture.fact(LongTurnFixture.ROUNDS);
        List<LoggedRequest> requests = wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing(carrying)));
        if (requests.size() != 1) {
            throw new AssertionError("expected one request carrying '" + carrying + "', found " + requests.size());
        }
        return request(requests.getFirst());
    }

    private List<Request> calls(String token) {
        List<LoggedRequest> requests = wiremock.find(WireMock.postRequestedFor(WireMock.urlEqualTo("/api/chat"))
                .withRequestBody(WireMock.containing(token))
                .withRequestBody(WireMock.notContaining("LANGUAGE_DECISION")));
        if (requests.size() < LongTurnFixture.ROUNDS + 1) {
            throw new AssertionError("expected at least " + (LongTurnFixture.ROUNDS + 1)
                    + " calls of the turn, found " + requests.size());
        }
        return requests.subList(0, LongTurnFixture.ROUNDS + 1).stream().map(LongTaskScenario::request).toList();
    }

    private static Request request(LoggedRequest request) {
        List<Request.Message> messages = new ArrayList<>();
        for (JsonNode message : JSON.readTree(request.getBodyAsString()).path("messages")) {
            messages.add(new Request.Message(message.path("role").asString(), message.path("content").asString()));
        }
        return new Request(messages);
    }

    private static String toolName(LongTurnFixture.Round round) {
        return "task" + Character.toUpperCase(round.tool().charAt(0)) + round.tool().substring(1);
    }

    private static String toolCallReply(String tool, String path) {
        return "{\"model\":\"" + MODEL + "\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"\",\"tool_calls\":[{\"function\":{\"name\":\"" + tool + "\","
                + "\"arguments\":{\"path\":\"" + path + "\"}}}]},"
                + "\"done\":true,\"done_reason\":\"stop\",\"prompt_eval_count\":5,\"eval_count\":3}";
    }

    private static String textReply(String text) {
        return "{\"model\":\"" + MODEL + "\",\"created_at\":\"" + TS + "\",\"message\":{\"role\":\"assistant\","
                + "\"content\":\"" + text + "\"},\"done\":true,\"done_reason\":\"stop\","
                + "\"prompt_eval_count\":9,\"eval_count\":4}";
    }

    private static String vector(int size) {
        StringBuilder embedding = new StringBuilder("[");
        for (int i = 0; i < size; i++) {
            embedding.append(i > 0 ? "," : "").append("0.01");
        }
        return embedding.append("]").toString();
    }
}

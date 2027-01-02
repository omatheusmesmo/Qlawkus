package dev.omatheusmesmo.qlawkus.usage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.openai.OpenAiTokenUsage;
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.CostConfig;
import dev.omatheusmesmo.qlawkus.model.TokenUsageNormalizer;
import dev.omatheusmesmo.qlawkus.model.TokenUsageSemantics;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import io.quarkiverse.langchain4j.cost.CacheTokenUsage;
import io.quarkiverse.langchain4j.cost.CacheTokenUsageExtractor;
import io.quarkiverse.langchain4j.cost.CacheTokenUsageResolver;
import io.quarkiverse.langchain4j.cost.Cost;
import io.quarkiverse.langchain4j.cost.CostEstimatorService;

class UsageRecorderTest {

    private static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    private static final Instant LATE_EVENING = Instant.parse("2027-01-02T02:30:00Z");
    private static final LocalDate FIRST = LocalDate.parse("2027-01-01");

    @TempDir
    Path root;

    private final AgentDeliveryContext delivery = new AgentDeliveryContext();
    private final CostEstimatorService costs = mock(CostEstimatorService.class);
    private final CostConfig prices = mock(CostConfig.class);
    private final Deque<Runnable> worker = new ArrayDeque<>();

    @Test
    void theTotalsAreTheCountsOfTheModelAndOutliveARestart() {
        UsageRecorder before = recorder(log());
        before.answered("primary", UsageOrigin.CHAT, answer("m", openAi(1000, 900, 10)));
        before.answered("primary", UsageOrigin.CHAT, answer("m", new TokenUsage(7, 3)));
        before.answered("fallback", UsageOrigin.CREW, answer("m", null));
        before.onStop(null);

        UsageRecorder after = recorder(log());
        after.answered("primary", UsageOrigin.CHAT, answer("m", new TokenUsage(1, 1)));

        assertEquals(Map.of(
                new UsageKey(FIRST, "primary", UsageOrigin.CHAT),
                new UsageTotals(3, 0, 1008, 900, 14, 0, BigDecimal.ZERO),
                new UsageKey(FIRST, "fallback", UsageOrigin.CREW),
                new UsageTotals(1, 1, 0, 0, 0, 0, BigDecimal.ZERO)), after.between(FIRST, FIRST));
    }

    @Test
    void aDayEndsAtMidnightOfTheAgent() {
        UsageRecorder recorder = recorder(log());

        recorder.answered("primary", UsageOrigin.CHAT, answer("m", new TokenUsage(1, 1)));
        worker.remove().run();

        assertEquals(FIRST, recorder.today());
        assertEquals(1, recorder.between(FIRST, FIRST).size());
        assertEquals(Map.of(), recorder.between(FIRST.plusDays(1), FIRST.plusDays(1)));
    }

    @Test
    void whatCannotBeSavedIsSavedWithTheNextCallAndCountedOnce() {
        AtomicBoolean down = new AtomicBoolean(true);
        UsageLog files = log();
        UsageRecorder recorder = recorder(new UsageLog() {
            @Override
            public void add(Map<UsageKey, UsageTotals> increments) {
                if (down.get()) {
                    throw new IllegalStateException("down");
                }
                files.add(increments);
            }

            @Override
            public SortedMap<UsageKey, UsageTotals> between(LocalDate from, LocalDate to) {
                return files.between(from, to);
            }
        });

        recorder.answered("primary", UsageOrigin.CHAT, answer("m", new TokenUsage(5, 1)));
        worker.remove().run();
        assertEquals(5, inputOf(recorder));

        down.set(false);
        recorder.answered("primary", UsageOrigin.CHAT, answer("m", new TokenUsage(6, 1)));
        worker.remove().run();
        assertEquals(11, inputOf(recorder));
        assertEquals(11, files.between(FIRST, FIRST).values().iterator().next().inputTokens());
    }

    @Test
    void aCostIsCountedForTheModelThatAnsweredAndOnlyInTheCurrencyOfThePrices() {
        when(prices.enabled()).thenReturn(true);
        when(prices.currency()).thenReturn("USD");
        when(costs.estimate(any())).thenAnswer(asked -> {
            ChatModelResponseContext context = asked.getArgument(0);
            return switch (context.chatRequest().parameters().modelName()) {
                case "known" -> new Cost(new BigDecimal("0.25"), "USD");
                case "euro" -> new Cost(BigDecimal.ONE, "EUR");
                default -> null;
            };
        });
        UsageRecorder recorder = recorder(log());

        for (String model : new String[] { "known", "euro", "other" }) {
            recorder.answered("primary", UsageOrigin.CHAT, answer(model, new TokenUsage(1, 1)));
        }

        UsageTotals totals = recorder.between(FIRST, FIRST).values().iterator().next();
        assertEquals(3, totals.calls());
        assertEquals(1, totals.pricedCalls());
        assertEquals(new BigDecimal("0.25"), totals.estimatedCost());
    }

    @Test
    void anOldStoredFileWithoutCacheWriteOrThinkingLoadsAsZero() throws IOException {
        Path file = Files.createDirectories(root.resolve("usage")).resolve(FIRST + ".json");
        Files.writeString(file, """
                [{"tier":"primary","origin":"CHAT","calls":2,"callsWithoutUsage":0,"inputTokens":500,
                  "cachedInputTokens":300,"outputTokens":40,"pricedCalls":2,"estimatedCost":"0.15"}]
                """);

        UsageTotals totals = recorder(log()).between(FIRST, FIRST).values().iterator().next();
        assertEquals(new UsageTotals(2, 0, 500, 300, 0, 40, 0, 2, new BigDecimal("0.15")), totals);
    }

    @Test
    void cacheWritesAndThinkingTokensAreNormalizedAndPersisted() {
        TokenUsageNormalizer normalizer = new TokenUsageNormalizer(
                new CacheTokenUsageResolver(List.of(new CacheTokenUsageExtractor() {
                    @Override
                    public boolean supports(TokenUsage usage) {
                        return usage instanceof BesideUsage;
                    }

                    @Override
                    public CacheTokenUsage extract(TokenUsage usage) {
                        BesideUsage beside = (BesideUsage) usage;
                        return new CacheTokenUsage(beside.cacheRead, beside.cacheWrite);
                    }
                })),
                List.of(new TokenUsageSemantics() {
                    @Override
                    public boolean supports(TokenUsage usage) {
                        return usage instanceof BesideUsage;
                    }

                    @Override
                    public boolean cacheBesideInput() {
                        return true;
                    }

                    @Override
                    public Integer thinkingTokens(TokenUsage usage) {
                        return ((BesideUsage) usage).thinking;
                    }

                    @Override
                    public boolean thinkingBesideOutput() {
                        return true;
                    }
                }));
        UsageRecorder before = new UsageRecorder(log(), delivery, Clock.fixed(LATE_EVENING, ZONE), worker::add,
                costs, prices, normalizer);
        before.answered("primary", UsageOrigin.CHAT, answer("m", new BesideUsage(100, 50, 800, 200, 75)));
        before.onStop(null);

        UsageTotals loaded = recorder(log()).between(FIRST, FIRST).values().iterator().next();
        assertEquals(new UsageTotals(1, 0, 1_100, 800, 200, 125, 75, 0, BigDecimal.ZERO), loaded);
    }

    private static final class BesideUsage extends TokenUsage {
        private final int cacheRead;
        private final int cacheWrite;
        private final int thinking;

        private BesideUsage(int input, int output, int cacheRead, int cacheWrite, int thinking) {
            super(input, output);
            this.cacheRead = cacheRead;
            this.cacheWrite = cacheWrite;
            this.thinking = thinking;
        }
    }

    @Test
    void aFileThatCannotBeReadIsKeptAsideAndItsDayStartsAgain() throws IOException {
        Path file = Files.createDirectories(root.resolve("usage")).resolve(FIRST + ".json");
        Files.writeString(file, "[{]");
        UsageRecorder recorder = recorder(log());

        recorder.answered("primary", UsageOrigin.CHAT, answer("m", new TokenUsage(2, 1)));
        worker.remove().run();

        assertEquals(2, inputOf(recorder));
        assertEquals("[{]", Files.readString(file.resolveSibling(FIRST + ".json.unreadable")));
    }

    @Test
    void theOriginIsReadFromTheTurnAndItsWorkload() {
        assertEquals(UsageOrigin.CHAT, origin("discord:42", WorkloadContext.INTERACTIVE, false));
        assertEquals(UsageOrigin.CHAT, origin("discord:42", WorkloadContext.BATCH, false));
        assertEquals(UsageOrigin.SCHEDULED, origin("discord:42", WorkloadContext.INTERACTIVE, true));
        assertEquals(UsageOrigin.SCHEDULED, origin(ConversationId.SHARED, WorkloadContext.BATCH, true));
        assertEquals(UsageOrigin.HEARTBEAT, origin(ConversationId.HEARTBEAT, WorkloadContext.BATCH, true));
        assertEquals(UsageOrigin.CREW, origin(ConversationId.crew("0123456789abcdef", "a"), WorkloadContext.CREW, true));
        assertEquals(UsageOrigin.CREW, WorkloadContext.callAs(WorkloadContext.CREW, () -> UsageOrigin.current(delivery)));
        assertEquals(UsageOrigin.MAINTENANCE,
                WorkloadContext.callAs(WorkloadContext.BATCH, () -> UsageOrigin.current(delivery)));
    }

    private UsageOrigin origin(String conversation, String workload, boolean unattended) {
        try (AgentDeliveryContext.Scope ignored = delivery.scoped(conversation, "discord", "42", unattended)) {
            AgentTurn turn = AgentTurn.open(conversation, "discord", false);
            try (AgentTurn.Binding bound = turn.bind()) {
                return WorkloadContext.callAs(workload, () -> UsageOrigin.current(delivery));
            } finally {
                turn.close("ok");
            }
        }
    }

    private static long inputOf(UsageRecorder recorder) {
        return recorder.between(FIRST, FIRST).values().iterator().next().inputTokens();
    }

    private UsageLog log() {
        return new MarkdownUsageLog(root.resolve("usage"));
    }

    private UsageRecorder recorder(UsageLog log) {
        return new UsageRecorder(log, delivery, Clock.fixed(LATE_EVENING, ZONE), worker::add, costs, prices);
    }

    private static ChatModelResponseContext answer(String model, TokenUsage usage) {
        ChatRequest request = ChatRequest.builder().messages(UserMessage.from("hi")).modelName(model).build();
        ChatResponse response = ChatResponse.builder().aiMessage(AiMessage.from("ok")).tokenUsage(usage).build();
        return new ChatModelResponseContext(response, request, ModelProvider.OPEN_AI, Map.of());
    }

    private static TokenUsage openAi(int input, int cached, int output) {
        return OpenAiTokenUsage.builder().inputTokenCount(input)
                .inputTokensDetails(OpenAiTokenUsage.InputTokensDetails.builder().cachedTokens(cached).build())
                .outputTokenCount(output).totalTokenCount(input + output).build();
    }
}

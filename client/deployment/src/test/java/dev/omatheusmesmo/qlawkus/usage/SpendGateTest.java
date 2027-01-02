package dev.omatheusmesmo.qlawkus.usage;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyChanged;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.config.CostConfig;
import dev.omatheusmesmo.qlawkus.config.SpendLimitConfig;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.TokenPriceCostEstimator;
import dev.omatheusmesmo.qlawkus.model.TokenUsageNormalizer;
import dev.omatheusmesmo.qlawkus.model.TokenUsageSemantics;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.quarkiverse.langchain4j.cost.CacheTokenUsage;
import io.quarkiverse.langchain4j.cost.CacheTokenUsageExtractor;
import io.quarkiverse.langchain4j.cost.CacheTokenUsageResolver;
import io.quarkiverse.langchain4j.cost.Cost;
import io.quarkiverse.langchain4j.cost.CostEstimatorService;

/** One token costs one cent here, so a call is as expensive as its input is long. */
class SpendGateTest {

    private static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    private static final Instant LATE_EVENING = Instant.parse("2027-01-31T02:30:00Z");

    @TempDir
    Path root;

    private final Clock clock = mock(Clock.class);
    private final CostConfig prices = mock(CostConfig.class);
    private final SpendLimitConfig config = mock(SpendLimitConfig.class);
    private final CostEstimatorService costs = mock(CostEstimatorService.class);
    private final OwnerChatDirectory chats = mock(OwnerChatDirectory.class);
    private final List<MessageCardReadyEvent> notices = new ArrayList<>();
    private final List<AutonomyChanged> reopened = new ArrayList<>();
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private UsageLog log;
    private UsageRecorder usage;
    private SpendGate gate;

    @BeforeEach
    void aDayLimitOfTen() {
        when(clock.getZone()).thenReturn(ZONE);
        at(LATE_EVENING);
        when(prices.enabled()).thenReturn(true);
        when(prices.currency()).thenReturn("USD");
        when(prices.inputPerMillion()).thenReturn(new BigDecimal("10000"));
        when(prices.outputPerMillion()).thenReturn(BigDecimal.ZERO);
        when(prices.models()).thenReturn(Map.of("local", price("0", "0"), "paid", price("3", "9")));
        when(costs.estimate(any())).thenAnswer(asked -> new Cost(new BigDecimal(
                ((ChatModelResponseContext) asked.getArgument(0)).chatResponse().tokenUsage().inputTokenCount())
                .movePointLeft(2), "USD"));
        when(config.warnAt()).thenReturn(new BigDecimal("0.8"));
        when(config.backgroundStopAt()).thenReturn(new BigDecimal("0.9"));
        when(config.onLimit()).thenReturn(SpendLimitConfig.Action.BLOCK);
        when(config.perDay()).thenReturn(Optional.of(BigDecimal.TEN));
        when(chats.mostRecent()).thenReturn(Optional.of(new OwnerChat("discord", "42", Instant.EPOCH)));
        log = new MarkdownUsageLog(root.resolve("usage"));
        start();
    }

    @Test
    void backgroundWorkStopsFirstAndTheChatsAtTheLimit() {
        spend(899);
        background();
        chat();

        spend(1);
        assertTrue(gate.holdsBackground());
        String refusal = assertThrows(SpendLimitReachedException.class, this::background).getMessage();
        assertEquals("I did not call the model, because background work stops at 90% of the spending limit of 10.00 USD "
                + "per day. It starts again on 2027-01-31 at midnight (America/Sao_Paulo). You can raise the limit on the "
                + "Overview page of the console.", refusal);
        chat();

        spend(99);
        chat();
        spend(1);
        assertTrue(assertThrows(SpendLimitReachedException.class, this::chat).getMessage()
                .startsWith("I did not call the model, because the spending limit of 10.00 USD per day is reached."));
        assertEquals(1, meters.get(AgentMeters.SPEND_REFUSED).tag("origin", "chat").counter().count());
        assertEquals(1, meters.get(AgentMeters.SPEND_USED).tag("period", "day").gauge().value());
    }

    @Test
    void withoutALimitNothingIsRefusedAndNobodyIsTold() {
        when(config.perDay()).thenReturn(Optional.empty());
        start();

        spend(1_000_000);

        chat();
        background();
        assertEquals(List.of(), notices);
        assertNull(gate.status().day().percent());
    }

    @Test
    void warnOnlySendsTheNoticesAndRefusesNothing() {
        when(config.onLimit()).thenReturn(SpendLimitConfig.Action.WARN_ONLY);

        spend(1200);

        chat();
        background();
        assertFalse(gate.holdsBackground());
        assertEquals(1, notices.size());
        assertTrue(textOf(notices.getFirst()).contains("warn-only"));
    }

    @Test
    void spendingLimitCountsCacheWritesAtTheirRateOrAtInputRate() {
        when(prices.inputPerMillion()).thenReturn(new BigDecimal("10000"));
        when(prices.cacheWriteInputPerMillion()).thenReturn(Optional.empty());
        when(prices.cachedInputPerMillion()).thenReturn(Optional.empty());
        when(prices.outputPerMillion()).thenReturn(BigDecimal.ZERO);
        when(prices.models()).thenReturn(Map.of(
                "local", price("0", "0"),
                "write-only", new Price(BigDecimal.ZERO, BigDecimal.ZERO, Optional.empty(), Optional.of(BigDecimal.TEN))));
        TokenUsageNormalizer normalizer = new TokenUsageNormalizer(
                new CacheTokenUsageResolver(List.of(new CacheTokenUsageExtractor() {
                    @Override
                    public boolean supports(TokenUsage usage) {
                        return usage instanceof BesideWriteUsage;
                    }

                    @Override
                    public CacheTokenUsage extract(TokenUsage usage) {
                        return new CacheTokenUsage(0, ((BesideWriteUsage) usage).cacheWrite);
                    }
                })),
                List.of(new TokenUsageSemantics() {
                    @Override
                    public boolean supports(TokenUsage usage) {
                        return usage instanceof BesideWriteUsage;
                    }

                    @Override
                    public boolean cacheBesideInput() {
                        return true;
                    }
                }));
        TokenPriceCostEstimator estimator = new TokenPriceCostEstimator(prices, normalizer);
        CostEstimatorService realCosts = new CostEstimatorService(List.of(estimator));
        usage = new UsageRecorder(log, new AgentDeliveryContext(), clock, Runnable::run, realCosts, prices, normalizer);
        gate = new SpendGate(usage, prices, config, root.resolve(SpendFile.NAME), chats, notices::add, reopened::add,
                new AgentMeters(meters), Runnable::run);
        gate.open();

        ChatResponse response = ChatResponse.builder().aiMessage(AiMessage.from("ok"))
                .tokenUsage(new BesideWriteUsage(100, 900)).build();
        usage.answered("primary", UsageOrigin.CHAT,
                new ChatModelResponseContext(response, request("paid-default"), ModelProvider.OPEN_AI, Map.of()));
        gate.counted();

        assertEquals(0, new BigDecimal("10.00").compareTo(gate.status().day().spent()));
        assertThrows(SpendLimitReachedException.class, this::chat);
        assertThrows(SpendLimitReachedException.class, () -> gate.admit(request("write-only")));
        assertDoesNotThrow(() -> gate.admit(request("local")));
    }

    private static final class BesideWriteUsage extends TokenUsage {
        private final int cacheWrite;

        private BesideWriteUsage(int input, int cacheWrite) {
            super(input, 0);
            this.cacheWrite = cacheWrite;
        }
    }

    @Test
    void aModelThatCostsNothingIsAlwaysCalled() {
        spend(1000);

        assertDoesNotThrow(() -> gate.admit(request("local")));
        assertThrows(SpendLimitReachedException.class, () -> gate.admit(request("paid")));
        assertThrows(SpendLimitReachedException.class, () -> gate.admit(request("unknown")));
    }

    @Test
    void aNewDayStartsAgainAtMidnightOfTheAgentAndWakesWhatWaited() {
        spend(1000);
        gate.check();
        assertEquals(List.of(), reopened);

        at(Instant.parse("2027-01-31T02:59:59Z"));
        assertThrows(SpendLimitReachedException.class, this::chat);

        at(Instant.parse("2027-01-31T03:00:00Z"));
        chat();
        background();
        gate.check();
        gate.check();
        assertEquals(List.of(new AutonomyChanged(false)), reopened);
    }

    @Test
    void theMonthHoldsTheDaysBeforeAlsoAfterARestartAndEndsWithIt() {
        when(config.perDay()).thenReturn(Optional.empty());
        when(config.perMonth()).thenReturn(Optional.of(BigDecimal.TEN));
        start();
        spend(600);
        at(Instant.parse("2027-01-31T12:00:00Z"));
        spend(400);
        start();

        assertTrue(assertThrows(SpendLimitReachedException.class, this::chat).getMessage()
                .contains("It starts again on 2027-02-01"));
        assertEquals(new BigDecimal("4.00"), gate.status().day().spent());
        assertEquals(100, gate.status().month().percent());

        at(Instant.parse("2027-02-01T03:00:00Z"));
        chat();
        background();
    }

    @Test
    void whenTheTotalsCannotBeReadBackgroundWorkWaitsAndTheChatsGoOn() {
        UsageLog files = log;
        boolean[] down = { true };
        log = new UsageLog() {
            @Override
            public void add(Map<UsageKey, UsageTotals> increments) {
                files.add(increments);
            }

            @Override
            public SortedMap<UsageKey, UsageTotals> between(LocalDate from, LocalDate to) {
                if (down[0]) {
                    throw new IllegalStateException("down");
                }
                return files.between(from, to);
            }
        };
        start();

        assertThrows(SpendLimitReachedException.class, this::background);
        chat();
        assertFalse(gate.status().complete());
        assertEquals("state=unreadable background=waiting", SpendDiagnostics.lines(gate.status()).getFirst().summary());

        down[0] = false;
        gate.check();
        background();
        assertTrue(gate.status().complete());
    }

    @Test
    void eachNoticeIsSentOnceInItsPeriodAlsoAfterARestart() {
        spend(799);
        assertEquals(0, notices.size());
        spend(1);
        spend(1);
        assertEquals(1, notices.size());
        MessageCardReadyEvent warning = notices.getFirst();
        assertEquals(MessageOrigin.SYSTEM_NOTICE, warning.origin());
        assertTrue(textOf(warning).contains("80% of the spending limit of this day is spent"), textOf(warning));
        warning.onDelivered().run();

        start();
        spend(1);
        assertEquals(1, notices.size());

        spend(300);
        spend(1);
        assertEquals(2, notices.size());
        assertTrue(textOf(notices.get(1)).contains("not even for your messages"), textOf(notices.get(1)));

        at(LATE_EVENING.plusSeconds(86_400));
        spend(850);
        assertEquals(3, notices.size());
    }

    @Test
    void aNoticeWaitsForAChatToSendItTo() {
        when(chats.mostRecent()).thenReturn(Optional.empty());
        spend(850);
        assertEquals(0, notices.size());

        when(chats.mostRecent()).thenReturn(Optional.of(new OwnerChat("discord", "42", Instant.EPOCH)));
        spend(1);
        assertEquals(1, notices.size());
    }

    @Test
    void theOwnerRaisesTheLimitWhichStaysAfterARestartUntilItIsReset() {
        spend(1000);
        gate.check();
        gate.change(new SpendLimits(new BigDecimal("20"), null));

        chat();
        background();
        assertEquals(List.of(new AutonomyChanged(false)), reopened);
        start();
        assertEquals("console", gate.status().source());
        assertEquals(50, gate.status().day().percent());
        spend(600);
        assertEquals(2, notices.size());

        gate.reset();
        assertEquals("configuration", gate.status().source());
        assertThrows(SpendLimitReachedException.class, this::chat);
    }

    @Test
    void limitsThatCannotBeReadHoldBackgroundWorkUntilTheyAreSetAgain() throws IOException {
        Files.writeString(root.resolve(SpendFile.NAME), "{\"limits\":{\"perDay\":\"a lot\"}}");
        when(config.perDay()).thenReturn(Optional.empty());
        start();

        assertThrows(SpendLimitReachedException.class, this::background);
        chat();
        gate.change(new SpendLimits(null, new BigDecimal("5")));
        background();
    }

    @Test
    void aLimitThatCouldNeverBeReachedFailsTheStart() {
        when(prices.enabled()).thenReturn(false);
        assertThrows(IllegalStateException.class, this::start);

        when(prices.enabled()).thenReturn(true);
        when(prices.inputPerMillion()).thenReturn(BigDecimal.ZERO);
        when(prices.models()).thenReturn(Map.of("local", price("0", "0")));
        assertThrows(IllegalStateException.class, this::start);
    }

    @ParameterizedTest
    @ValueSource(strings = { "0", "-1", "1e999999999", "1e-999999999", "1000000001" })
    void aLimitThatMakesNoSenseIsRefused(String amount) {
        assertThrows(IllegalArgumentException.class, () -> new SpendLimits(new BigDecimal(amount), null));
    }

    private void start() {
        usage = new UsageRecorder(log, new AgentDeliveryContext(), clock, Runnable::run, costs, prices);
        gate = new SpendGate(usage, prices, config, root.resolve(SpendFile.NAME), chats, notices::add, reopened::add,
                new AgentMeters(meters), Runnable::run);
        gate.open();
    }

    private void spend(int cents) {
        ChatResponse response = ChatResponse.builder().aiMessage(AiMessage.from("ok"))
                .tokenUsage(new TokenUsage(cents, 0)).build();
        usage.answered("primary", UsageOrigin.CHAT,
                new ChatModelResponseContext(response, request("paid"), ModelProvider.OPEN_AI, Map.of()));
        gate.counted();
    }

    private void chat() {
        gate.admit(request("paid"));
    }

    private void background() {
        WorkloadContext.runAs(WorkloadContext.BATCH, () -> gate.admit(request("paid")));
    }

    private void at(Instant now) {
        when(clock.instant()).thenReturn(now);
    }

    private static String textOf(MessageCardReadyEvent notice) {
        return notice.card().toString();
    }

    private static ChatRequest request(String model) {
        return ChatRequest.builder().messages(UserMessage.from("hi")).modelName(model).build();
    }

    private record Price(BigDecimal inputPerMillion, BigDecimal outputPerMillion,
            Optional<BigDecimal> cachedInputPerMillion, Optional<BigDecimal> cacheWriteInputPerMillion)
            implements
                CostConfig.ModelPrice {
    }

    private static CostConfig.ModelPrice price(String input, String output) {
        return new Price(new BigDecimal(input), new BigDecimal(output), Optional.empty(), Optional.empty());
    }
}

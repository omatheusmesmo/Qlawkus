package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.openai.OpenAiTokenUsage;
import dev.langchain4j.model.output.TokenUsage;
import io.quarkiverse.langchain4j.cost.CacheTokenUsage;
import io.quarkiverse.langchain4j.cost.CacheTokenUsageExtractor;
import io.quarkiverse.langchain4j.cost.CacheTokenUsageResolver;
import io.quarkiverse.langchain4j.openai.common.runtime.OpenAiCacheTokenUsageExtractor;

class TokenUsageNormalizerTest {

    @Test
    void openAiKeepsCachedAndReasoningInsideInputAndOutputAndReadsCacheWrite() {
        OpenAiTokenUsage usage = OpenAiTokenUsage.builder()
                .inputTokenCount(1_000)
                .inputTokensDetails(OpenAiTokenUsage.InputTokensDetails.builder()
                        .cachedTokens(600)
                        .cacheWriteTokens(150)
                        .build())
                .outputTokenCount(400)
                .outputTokensDetails(OpenAiTokenUsage.OutputTokensDetails.builder()
                        .reasoningTokens(250)
                        .build())
                .totalTokenCount(1_400)
                .build();

        NormalizedTokenUsage normalized = TokenUsageNormalizer.defaults().normalize(usage);

        assertEquals(1_000, normalized.inputTokens());
        assertEquals(600, normalized.cachedInputTokens());
        assertEquals(150, normalized.cacheWriteInputTokens());
        assertEquals(250, normalized.uncachedInputTokens());
        assertEquals(400, normalized.outputTokens());
        assertEquals(250, normalized.thinkingTokens());
    }

    @Test
    void plainTokenUsageLeavesCacheAndThinkingUnknown() {
        NormalizedTokenUsage normalized = TokenUsageNormalizer.defaults().normalize(new TokenUsage(70, 30));

        assertEquals(70, normalized.inputTokens());
        assertNull(normalized.cachedInputTokens());
        assertNull(normalized.cacheWriteInputTokens());
        assertEquals(70, normalized.uncachedInputTokens());
        assertEquals(30, normalized.outputTokens());
        assertNull(normalized.thinkingTokens());
    }

    @Test
    void openAiWithZeroCachedKeepsZeroAndMissingDetailsStayUnknown() {
        OpenAiTokenUsage zero = OpenAiTokenUsage.builder()
                .inputTokenCount(500)
                .inputTokensDetails(OpenAiTokenUsage.InputTokensDetails.builder().cachedTokens(0).build())
                .outputTokenCount(20)
                .build();
        OpenAiTokenUsage missing = OpenAiTokenUsage.builder()
                .inputTokenCount(500)
                .outputTokenCount(20)
                .build();

        TokenUsageNormalizer normalizer = TokenUsageNormalizer.defaults();
        assertEquals(0, normalizer.normalize(zero).cachedInputTokens());
        assertNull(normalizer.normalize(missing).cachedInputTokens());
    }

    @Test
    void besideInputCacheReadAndWriteAreAddedToInputWithoutDoubleCounting() {
        BesideInputUsage usage = new BesideInputUsage(100, 50, 800, 200);
        TokenUsageNormalizer normalizer = new TokenUsageNormalizer(
                new CacheTokenUsageResolver(List.of(new OpenAiCacheTokenUsageExtractor(), new BesideInputExtractor())),
                List.of(new OpenAiTokenUsageSemantics(), new BesideInputSemantics()));

        NormalizedTokenUsage normalized = normalizer.normalize(usage);

        assertEquals(1_100, normalized.inputTokens());
        assertEquals(800, normalized.cachedInputTokens());
        assertEquals(200, normalized.cacheWriteInputTokens());
        assertEquals(100, normalized.uncachedInputTokens());
        assertEquals(50, normalized.outputTokens());
        assertNull(normalized.thinkingTokens());
    }

    @Test
    void besideOutputThinkingTokensAreAddedToOutputWithoutTouchingInput() {
        BesideOutputUsage usage = new BesideOutputUsage(1_000, 200, 400, 300);
        TokenUsageNormalizer normalizer = new TokenUsageNormalizer(
                new CacheTokenUsageResolver(List.of(new BesideOutputExtractor())),
                List.of(new BesideOutputSemantics()));

        NormalizedTokenUsage normalized = normalizer.normalize(usage);

        assertEquals(1_000, normalized.inputTokens());
        assertEquals(400, normalized.cachedInputTokens());
        assertNull(normalized.cacheWriteInputTokens());
        assertEquals(600, normalized.uncachedInputTokens());
        assertEquals(500, normalized.outputTokens());
        assertEquals(300, normalized.thinkingTokens());
    }

    @Test
    void nullUsageProducesAllNullCounts() {
        NormalizedTokenUsage normalized = TokenUsageNormalizer.defaults().normalize(null);

        assertNull(normalized.inputTokens());
        assertNull(normalized.cachedInputTokens());
        assertNull(normalized.cacheWriteInputTokens());
        assertNull(normalized.uncachedInputTokens());
        assertNull(normalized.outputTokens());
        assertNull(normalized.thinkingTokens());
    }

    @Test
    void theBudgetOfAWorkerCountsTheTokensBesideTheInput() {
        TokenUsageNormalizer normalizer = new TokenUsageNormalizer(
                new CacheTokenUsageResolver(List.of(new BesideInputExtractor())), List.of(new BesideInputSemantics()));
        AtomicInteger spent = new AtomicInteger();
        ModelScope.Budget budget = new ModelScope.Budget() {
            @Override
            public boolean exhausted() {
                return false;
            }

            @Override
            public void spent(int tokens) {
                spent.addAndGet(tokens);
            }

            @Override
            public void observedText(String text) {
            }
        };

        ModelScope.callAs(null, budget, () -> ServedTier.answered(ServedTier.PRIMARY, ChatResponse.builder()
                .aiMessage(AiMessage.from("done")).tokenUsage(new BesideInputUsage(100, 50, 800, 200)).build(),
                normalizer));

        assertEquals(1_150, spent.get());
    }

    @Test
    void theTotalIsNeverBelowTheOneTheProviderReports() {
        assertEquals(40, TokenUsageNormalizer.defaults().total(new TokenUsage(10, 5, 40)));
        assertEquals(0, TokenUsageNormalizer.defaults().total(null));
    }

    private static final class BesideInputUsage extends TokenUsage {
        private final int cacheRead;
        private final int cacheWrite;

        private BesideInputUsage(int input, int output, int cacheRead, int cacheWrite) {
            super(input, output);
            this.cacheRead = cacheRead;
            this.cacheWrite = cacheWrite;
        }
    }

    private static final class BesideInputExtractor implements CacheTokenUsageExtractor {
        @Override
        public boolean supports(TokenUsage usage) {
            return usage instanceof BesideInputUsage;
        }

        @Override
        public CacheTokenUsage extract(TokenUsage usage) {
            BesideInputUsage beside = (BesideInputUsage) usage;
            return new CacheTokenUsage(beside.cacheRead, beside.cacheWrite);
        }
    }

    private static final class BesideInputSemantics implements TokenUsageSemantics {
        @Override
        public boolean supports(TokenUsage usage) {
            return usage instanceof BesideInputUsage;
        }

        @Override
        public boolean cacheBesideInput() {
            return true;
        }
    }

    private static final class BesideOutputUsage extends TokenUsage {
        private final int cached;
        private final int thoughts;

        private BesideOutputUsage(int input, int output, int cached, int thoughts) {
            super(input, output);
            this.cached = cached;
            this.thoughts = thoughts;
        }
    }

    private static final class BesideOutputExtractor implements CacheTokenUsageExtractor {
        @Override
        public boolean supports(TokenUsage usage) {
            return usage instanceof BesideOutputUsage;
        }

        @Override
        public CacheTokenUsage extract(TokenUsage usage) {
            return new CacheTokenUsage(((BesideOutputUsage) usage).cached, null);
        }
    }

    private static final class BesideOutputSemantics implements TokenUsageSemantics {
        @Override
        public boolean supports(TokenUsage usage) {
            return usage instanceof BesideOutputUsage;
        }

        @Override
        public Integer thinkingTokens(TokenUsage usage) {
            return ((BesideOutputUsage) usage).thoughts;
        }

        @Override
        public boolean thinkingBesideOutput() {
            return true;
        }
    }
}

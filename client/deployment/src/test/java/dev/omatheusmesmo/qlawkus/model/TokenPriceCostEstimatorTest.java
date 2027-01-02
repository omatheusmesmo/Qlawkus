package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.openai.OpenAiTokenUsage;
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.config.CostConfig;
import io.quarkiverse.langchain4j.cost.CacheTokenUsage;
import io.quarkiverse.langchain4j.cost.CacheTokenUsageExtractor;
import io.quarkiverse.langchain4j.cost.CacheTokenUsageResolver;
import io.quarkiverse.langchain4j.cost.CostEstimator;

/**
 * Pins the arithmetic behind {@code gen_ai.client.estimated_cost}. A cost series is read as fact once
 * it reaches a dashboard, so the cases that matter here are the ones that would publish a confident
 * wrong number: prices left at their default, a provider that reports no token counts, and a model
 * whose rate differs from the fallback's.
 */
class TokenPriceCostEstimatorTest {

    @Test
    void estimatingIsOffUntilPricesAreEntered() {
        assertFalse(estimator(config(false, "0.5", "1.5", Map.of())).supports(context("any", 1, 1)),
                "a default-priced zero would look like a measured zero");
    }

    @Test
    void anUnpricedModelIsLeftToTheProviderBuiltIns() {
        assertFalse(estimator(config(true, "0", "0", Map.of())).supports(context("gpt-4o", 1, 1)),
                "claiming every call and answering zero would shadow the provider estimator that knows the real rate");
    }

    @Test
    void pricesInputAndOutputSeparately() {
        CostEstimator.CostResult result = estimator(config(true, "2", "10", Map.of()))
                .estimate(context("primary", 1_000_000, 500_000));

        assertEquals(0, new BigDecimal("2").compareTo(result.inputTokensCost()));
        assertEquals(0, new BigDecimal("5").compareTo(result.outputTokensCost()),
                "output is priced on its own rate, which is where the bill usually grows");
        assertEquals("USD", result.currency());
    }

    @Test
    void aPerModelRateOverridesTheDefault() {
        CostConfig config = config(true, "2", "10",
                Map.of("ollama-local", price("0", "0")));

        CostEstimator.CostResult result = estimator(config)
                .estimate(context("ollama-local", 1_000_000, 1_000_000));

        assertEquals(0, BigDecimal.ZERO.compareTo(result.inputTokensCost()),
                "a self-hosted fallback must not be billed at the primary's rate");
        assertEquals(0, BigDecimal.ZERO.compareTo(result.outputTokensCost()));
    }

    @Test
    void anUnpricedModelFallsBackToTheDefaultRate() {
        CostEstimator.CostResult result = estimator(config(true, "2", "10", Map.of("other", price("99", "99"))))
                .estimate(context("primary", 1_000_000, 0));

        assertEquals(0, new BigDecimal("2").compareTo(result.inputTokensCost()));
    }

    /**
     * Not every provider reports usage. Charging nothing states what is known; inferring a count
     * would invent the number the metric exists to report.
     */
    @Test
    void missingTokenCountsCostNothing() {
        CostEstimator.CostResult result = estimator(config(true, "2", "10", Map.of()))
                .estimate(context("primary", null, null));

        assertEquals(0, BigDecimal.ZERO.compareTo(result.inputTokensCost()));
        assertEquals(0, BigDecimal.ZERO.compareTo(result.outputTokensCost()));
    }

    /** OpenAI-compatible providers count the cached tokens inside the input, so they must not be billed twice. */
    @Test
    void cachedInputIsPricedAtItsOwnRateAndTheRestAtTheInputRate() {
        CostEstimator.CostResult result = estimator(config(true, "2", "0.5", "10", Map.of()))
                .estimate(context("primary", cachedUsage(1_000_000, 800_000, 100_000)));

        assertEquals(0, new BigDecimal("0.4").compareTo(result.inputTokensCost()));
        assertEquals(0, new BigDecimal("0.4").compareTo(result.cacheReadTokensCost()));
        assertEquals(0, new BigDecimal("1").compareTo(result.outputTokensCost()));
    }

    @Test
    void withoutACachedRateCachedInputCostsWhatInputCosts() {
        CostEstimator.CostResult result = estimator(config(true, "2", "10", Map.of()))
                .estimate(context("primary", cachedUsage(1_000_000, 800_000, 0)));

        assertEquals(0, new BigDecimal("2").compareTo(result.inputTokensCost().add(result.cacheReadTokensCost())));
    }

    @Test
    void aModelWithItsOwnPricesNeverBorrowsTheDefaultCachedRate() {
        CostConfig config = config(true, "2", "0.5", "10",
                Map.of("own", price("4", "1", "0"), "plain", price("4", "0")));

        assertEquals(0, new BigDecimal("1").compareTo(estimator(config)
                .estimate(context("own", cachedUsage(1_000_000, 1_000_000, 0))).cacheReadTokensCost()));
        assertEquals(0, new BigDecimal("4").compareTo(estimator(config)
                .estimate(context("plain", cachedUsage(1_000_000, 1_000_000, 0))).cacheReadTokensCost()));
    }

    @Test
    void cacheWritesArePricedAtTheirOwnRateOrAsInputWhenUnset() {
        TokenUsageNormalizer normalizer = besideInputNormalizer();
        BesideInputUsage usage = new BesideInputUsage(1_000_000, 1_000_000, 1_000_000, 1_000_000);

        CostEstimator.CostResult withRate = new TokenPriceCostEstimator(
                config(true, "3", "0.3", "3.75", "15", Map.of()), normalizer)
                .estimate(context("primary", usage));
        assertEquals(0, new BigDecimal("3").compareTo(withRate.inputTokensCost()));
        assertEquals(0, new BigDecimal("0.3").compareTo(withRate.cacheReadTokensCost()));
        assertEquals(0, new BigDecimal("3.75").compareTo(withRate.cacheCreationTokensCost()));
        assertEquals(0, new BigDecimal("15").compareTo(withRate.outputTokensCost()));

        CostEstimator.CostResult withoutRate = new TokenPriceCostEstimator(
                config(true, "3", "0.3", null, "15", Map.of()), normalizer)
                .estimate(context("primary", usage));
        assertEquals(0, new BigDecimal("3").compareTo(withoutRate.cacheCreationTokensCost()));
    }

    @Test
    void aModelWithItsOwnPricesNeverBorrowsTheDefaultCacheWriteRate() {
        CostConfig config = config(true, "3", "0.3", "3.75", "15",
                Map.of("own", price("4", "0.4", "5", "0"), "plain", price("4", null, null, "0")));
        TokenPriceCostEstimator estimator = new TokenPriceCostEstimator(config, besideInputNormalizer());
        BesideInputUsage usage = new BesideInputUsage(0, 0, 0, 1_000_000);

        assertEquals(0, new BigDecimal("5").compareTo(estimator.estimate(context("own", usage)).cacheCreationTokensCost()));
        assertEquals(0, new BigDecimal("4").compareTo(estimator.estimate(context("plain", usage)).cacheCreationTokensCost()));
    }

    @Test
    void aRateOfZeroCostsNothingEvenWithTokens() {
        CostEstimator.CostResult result = estimator(config(true, "0", "0", Map.of("free", price("0", "0"))))
                .estimate(context("free", 5_000, 5_000));

        assertEquals(0, BigDecimal.ZERO.compareTo(result.inputTokensCost()));
    }

    @Test
    void supportsFollowsTheEnabledFlag() {
        assertTrue(estimator(config(true, "1", "1", Map.of())).supports(context("primary", 1, 1)));
    }

    // ------------------------------------------------------------------ setup

    private static TokenPriceCostEstimator estimator(CostConfig config) {
        TokenPriceCostEstimator estimator = new TokenPriceCostEstimator(config);
        return estimator;
    }

    private static CostConfig.ModelPrice price(String input, String output) {
        return price(input, null, output);
    }

    private static CostConfig.ModelPrice price(String input, String cached, String output) {
        return price(input, cached, null, output);
    }

    private static CostConfig.ModelPrice price(String input, String cached, String cacheWrite, String output) {
        return new CostConfig.ModelPrice() {
            @Override
            public Optional<BigDecimal> cachedInputPerMillion() {
                return Optional.ofNullable(cached).map(BigDecimal::new);
            }

            @Override
            public Optional<BigDecimal> cacheWriteInputPerMillion() {
                return Optional.ofNullable(cacheWrite).map(BigDecimal::new);
            }

            @Override
            public BigDecimal inputPerMillion() {
                return new BigDecimal(input);
            }

            @Override
            public BigDecimal outputPerMillion() {
                return new BigDecimal(output);
            }
        };
    }

    private static CostConfig config(boolean enabled, String input, String output,
            Map<String, CostConfig.ModelPrice> models) {
        return config(enabled, input, null, null, output, models);
    }

    private static CostConfig config(boolean enabled, String input, String cached, String output,
            Map<String, CostConfig.ModelPrice> models) {
        return config(enabled, input, cached, null, output, models);
    }

    private static CostConfig config(boolean enabled, String input, String cached, String cacheWrite, String output,
            Map<String, CostConfig.ModelPrice> models) {
        return new CostConfig() {
            @Override
            public Optional<BigDecimal> cachedInputPerMillion() {
                return Optional.ofNullable(cached).map(BigDecimal::new);
            }

            @Override
            public Optional<BigDecimal> cacheWriteInputPerMillion() {
                return Optional.ofNullable(cacheWrite).map(BigDecimal::new);
            }

            @Override
            public boolean enabled() {
                return enabled;
            }

            @Override
            public String currency() {
                return "USD";
            }

            @Override
            public BigDecimal inputPerMillion() {
                return new BigDecimal(input);
            }

            @Override
            public BigDecimal outputPerMillion() {
                return new BigDecimal(output);
            }

            @Override
            public Map<String, ModelPrice> models() {
                return models;
            }
        };
    }

    private static TokenUsageNormalizer besideInputNormalizer() {
        return new TokenUsageNormalizer(
                new CacheTokenUsageResolver(List.of(new CacheTokenUsageExtractor() {
                    @Override
                    public boolean supports(TokenUsage usage) {
                        return usage instanceof BesideInputUsage;
                    }

                    @Override
                    public CacheTokenUsage extract(TokenUsage usage) {
                        BesideInputUsage beside = (BesideInputUsage) usage;
                        return new CacheTokenUsage(beside.cacheRead, beside.cacheWrite);
                    }
                })),
                List.of(new TokenUsageSemantics() {
                    @Override
                    public boolean supports(TokenUsage usage) {
                        return usage instanceof BesideInputUsage;
                    }

                    @Override
                    public boolean cacheBesideInput() {
                        return true;
                    }
                }));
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

    private static TokenUsage cachedUsage(int input, int cached, int output) {
        return OpenAiTokenUsage.builder()
                .inputTokenCount(input)
                .inputTokensDetails(OpenAiTokenUsage.InputTokensDetails.builder().cachedTokens(cached).build())
                .outputTokenCount(output)
                .totalTokenCount(input + output)
                .build();
    }

    private static CostEstimator.CostContext context(String model, Integer input, Integer output) {
        return context(model, new TokenUsage(input, output));
    }

    private static CostEstimator.CostContext context(String model, TokenUsage usage) {
        ChatResponse response = ChatResponse.builder().aiMessage(AiMessage.from("ok")).tokenUsage(usage).build();
        ChatRequest request = ChatRequest.builder().messages(UserMessage.from("hi")).build();
        ChatModelResponseContext responseContext = new ChatModelResponseContext(response, request, ModelProvider.OPEN_AI,
                new HashMap<>());
        return new CostEstimator.CostContext() {
            @Override
            public Integer inputTokens() {
                return usage.inputTokenCount();
            }

            @Override
            public Integer outputTokens() {
                return usage.outputTokenCount();
            }

            @Override
            public String model() {
                return model;
            }

            @Override
            public ChatModelResponseContext responseContext() {
                return responseContext;
            }
        };
    }
}

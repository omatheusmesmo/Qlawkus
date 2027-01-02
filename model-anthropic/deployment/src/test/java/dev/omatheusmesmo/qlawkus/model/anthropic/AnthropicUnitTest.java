package dev.omatheusmesmo.qlawkus.model.anthropic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.enterprise.inject.Instance;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.anthropic.AnthropicTokenUsage;
import dev.langchain4j.model.anthropic.internal.api.AnthropicStreamingException;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.request.ToolChoice;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.config.CostConfig;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.model.ModelProblems;
import dev.omatheusmesmo.qlawkus.model.NormalizedTokenUsage;
import dev.omatheusmesmo.qlawkus.model.TokenPriceCostEstimator;
import dev.omatheusmesmo.qlawkus.model.TokenUsageNormalizer;
import io.quarkiverse.langchain4j.anthropic.runtime.AnthropicCacheTokenUsageExtractor;
import io.quarkiverse.langchain4j.cost.CacheTokenUsageResolver;
import io.quarkiverse.langchain4j.cost.CostEstimator;

class AnthropicUnitTest {

    @Test
    void anthropicUsageCountsCacheReadsAndWritesBesideInputAndPricesEachBucket() {
        AnthropicTokenUsageSemantics semantics = new AnthropicTokenUsageSemantics();
        assertTrue(semantics.cacheBesideInput());
        assertFalse(semantics.thinkingBesideOutput());
        assertTrue(semantics.supports(AnthropicTokenUsage.builder().inputTokenCount(10).outputTokenCount(5).build()));
        assertFalse(semantics.supports(new TokenUsage(10, 5)));

        TokenUsageNormalizer normalizer = new TokenUsageNormalizer(
                new CacheTokenUsageResolver(List.of(new AnthropicCacheTokenUsageExtractor())),
                List.of(semantics));
        AnthropicTokenUsage raw = AnthropicTokenUsage.builder()
                .inputTokenCount(1000)
                .cacheReadInputTokens(2000)
                .cacheCreationInputTokens(500)
                .outputTokenCount(400)
                .build();

        NormalizedTokenUsage normalized = normalizer.normalize(raw);
        assertEquals(3500, normalized.inputTokens());
        assertEquals(2000, normalized.cachedInputTokens());
        assertEquals(500, normalized.cacheWriteInputTokens());
        assertEquals(400, normalized.outputTokens());
        assertEquals(3900, normalizer.total(raw));

        CostConfig costConfig = new CostConfig() {
            @Override
            public boolean enabled() {
                return true;
            }

            @Override
            public String currency() {
                return "USD";
            }

            @Override
            public BigDecimal inputPerMillion() {
                return new BigDecimal("3.00");
            }

            @Override
            public Optional<BigDecimal> cachedInputPerMillion() {
                return Optional.of(new BigDecimal("0.30"));
            }

            @Override
            public Optional<BigDecimal> cacheWriteInputPerMillion() {
                return Optional.of(new BigDecimal("3.75"));
            }

            @Override
            public BigDecimal outputPerMillion() {
                return new BigDecimal("15.00");
            }

            @Override
            public Map<String, ModelPrice> models() {
                return Map.of();
            }
        };
        TokenPriceCostEstimator estimator = new TokenPriceCostEstimator(costConfig, normalizer);
        CostEstimator.CostResult cost = estimator.estimate(context("claude-sonnet-5-6", raw));
        assertEquals(0, new BigDecimal("0.003").compareTo(cost.inputTokensCost()),
                () -> "input cost was " + cost.inputTokensCost());
        assertEquals(0, new BigDecimal("0.0006").compareTo(cost.cacheReadTokensCost()),
                () -> "cached input cost was " + cost.cacheReadTokensCost());
        assertEquals(0, new BigDecimal("0.001875").compareTo(cost.cacheCreationTokensCost()),
                () -> "cache write cost was " + cost.cacheCreationTokensCost());
        assertEquals(0, new BigDecimal("0.006").compareTo(cost.outputTokensCost()),
                () -> "output cost was " + cost.outputTokensCost());
        assertEquals("USD", cost.currency());
    }

    private static CostEstimator.CostContext context(String model, TokenUsage usage) {
        ChatResponse response = ChatResponse.builder().aiMessage(AiMessage.from("ok")).tokenUsage(usage).build();
        ChatRequest request = ChatRequest.builder().messages(UserMessage.from("hi")).build();
        ChatModelResponseContext responseContext = new ChatModelResponseContext(response, request,
                ModelProvider.ANTHROPIC, new HashMap<>());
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

    @Test
    void streamingErrorsMapToHttpBackedExceptionsWithModelProblemHints() {
        Throwable auth = AnthropicStreamErrors.classify(
                new AnthropicStreamingException("bad key", "authentication_error"));
        assertInstanceOf(AuthenticationException.class, auth);
        assertEquals(401, Problems.httpStatus(auth));
        assertTrue(ModelProblems.explain(auth).contains("LLM_API_KEY"));

        Throwable permission = AnthropicStreamErrors.classify(
                new AnthropicStreamingException("forbidden", "permission_error"));
        assertInstanceOf(AuthenticationException.class, permission);
        assertEquals(403, Problems.httpStatus(permission));

        Throwable missing = AnthropicStreamErrors.classify(
                new AnthropicStreamingException("gone", "not_found_error"));
        assertInstanceOf(ModelNotFoundException.class, missing);
        assertEquals(404, Problems.httpStatus(missing));
        assertTrue(ModelProblems.explain(missing).contains("LLM_CHAT_MODEL"));

        Throwable badRequest = AnthropicStreamErrors.classify(
                new AnthropicStreamingException("secret text", "invalid_request_error"));
        assertInstanceOf(InvalidRequestException.class, badRequest);
        assertEquals(400, Problems.httpStatus(badRequest));
        assertFalse(ModelProblems.explain(badRequest).contains("secret text"));

        Throwable rate = AnthropicStreamErrors.classify(
                new AnthropicStreamingException("slow down", "rate_limit_error"));
        assertInstanceOf(RateLimitException.class, rate);
        assertEquals(429, Problems.httpStatus(rate));

        Throwable overloaded = AnthropicStreamErrors.classify(
                new AnthropicStreamingException("busy", "overloaded_error"));
        assertInstanceOf(InternalServerException.class, overloaded);
        assertEquals(529, Problems.httpStatus(overloaded));

        Throwable api = AnthropicStreamErrors.classify(
                new AnthropicStreamingException("oops", "api_error"));
        assertInstanceOf(InternalServerException.class, api);
        assertEquals(500, Problems.httpStatus(api));

        RuntimeException unknown = new AnthropicStreamingException("weird", "something_new");
        assertSame(unknown, AnthropicStreamErrors.classify(unknown));
    }

    @Test
    void sanitizeDropsSamplingParametersAndForcedToolChoice() {
        ChatRequest dirty = ChatRequest.builder()
                .messages(UserMessage.from("hi"))
                .parameters(ChatRequestParameters.builder()
                        .temperature(0.5)
                        .topP(0.9)
                        .topK(40)
                        .toolChoice(ToolChoice.REQUIRED)
                        .maxOutputTokens(500)
                        .build())
                .build();

        ChatRequest cleaned = AnthropicTierSource.sanitize(dirty);
        assertNull(cleaned.temperature());
        assertNull(cleaned.topP());
        assertNull(cleaned.topK());
        assertNull(cleaned.toolChoice());
        assertEquals(500, cleaned.maxOutputTokens());

        ChatRequest clean = ChatRequest.builder()
                .messages(UserMessage.from("hi"))
                .parameters(ChatRequestParameters.builder().maxOutputTokens(500).build())
                .build();
        assertSame(clean, AnthropicTierSource.sanitize(clean));
    }

    @Test
    void kindAnswersWithoutResolvingAnyModel() {
        AnthropicTierSource source = new AnthropicTierSource(throwing(), throwing(), throwing(), throwing(), null);
        assertEquals("anthropic", source.kind());
    }

    @SuppressWarnings("unchecked")
    private static <T> Instance<T> throwing() {
        return (Instance<T>) Proxy.newProxyInstance(
                AnthropicUnitTest.class.getClassLoader(),
                new Class<?>[] { Instance.class },
                (proxy, method, args) -> {
                    throw new AssertionError("Should not resolve model: " + method.getName());
                });
    }
}

package dev.omatheusmesmo.qlawkus.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;

/**
 * Locks the provider-kind base-url resolution precedence.
 *
 * <p>
 * The factory emits config at ordinal 90 and must only honor a value that an out-ranking source
 * (ordinal &gt; 90: env, application.properties) sets. The regression this guards: the native key
 * {@code quarkus.langchain4j.openai."primary".base-url} resolves to the openai extension's
 * {@code @WithDefault} ({@code https://api.openai.com/v1/}) at the lowest ordinal during bootstrap;
 * reading it back silently routed a non-OpenAI provider (e.g. NVIDIA) to the OpenAI endpoint, where
 * the provider key was rejected. An explicit native value (high ordinal) must still be honored, since
 * the embedding inherits the primary base-url from it.
 */
class LlmKindConfigSourceFactoryTest {

    private static final String PRIMARY_BASE_URL = "quarkus.langchain4j.openai.\"primary\".base-url";
    private static final String EMBEDDING_BASE_URL = "qlawkus.embedding.base-url";
    private static final String NVIDIA_BASE_URL = "https://integrate.api.nvidia.com/v1";
    private static final String OPENAI_DEFAULT_BASE_URL = "https://api.openai.com/v1/";

    private static final int DEFAULT_SOURCE_ORDINAL = 0;
    private static final int OVERRIDE_SOURCE_ORDINAL = 300;

    @Test
    void nvidiaKindIgnoresOpenAiDefaultAndRoutesBothModelsToNvidia() {
        SmallRyeConfig config = new SmallRyeConfigBuilder()
                .withSources(new LlmKindConfigSourceFactory())
                .withSources(new PropertiesConfigSource(
                        Map.of("LLM_KIND", "nvidia"), "env", OVERRIDE_SOURCE_ORDINAL))
                // Mimics the openai extension's @WithDefault base-url present at the lowest ordinal.
                .withSources(new PropertiesConfigSource(
                        Map.of(PRIMARY_BASE_URL, OPENAI_DEFAULT_BASE_URL),
                        "fake-openai-default", DEFAULT_SOURCE_ORDINAL))
                .build();

        assertEquals(NVIDIA_BASE_URL, config.getConfigValue(PRIMARY_BASE_URL).getValue());
        assertEquals(NVIDIA_BASE_URL, config.getConfigValue(EMBEDDING_BASE_URL).getValue());
    }

    /**
     * The NVIDIA default must be a model the provider still serves. {@code nvidia/nv-embedqa-e5-v5}
     * was retired on 2026-08-25 and answers 410, which failed every turn, since active memory embeds
     * the query before each reply (#357). Its successor only produces 2048 dimensions.
     */
    @Test
    void nvidiaKindDefaultsToALiveEmbeddingModelAtItsNativeDimension() {
        SmallRyeConfig config = new SmallRyeConfigBuilder()
                .withSources(new LlmKindConfigSourceFactory())
                .withSources(new PropertiesConfigSource(
                        Map.of("LLM_KIND", "nvidia"), "env", OVERRIDE_SOURCE_ORDINAL))
                .build();

        assertEquals("nvidia/nemotron-3.5-embed-1b",
                config.getConfigValue("qlawkus.embedding.model-name").getValue());
        assertEquals("2048", config.getConfigValue("qlawkus.embedding.vector-size").getValue());
        assertNull(config.getConfigValue("qlawkus.embedding.dimensions").getValue(),
                "the local cache needs the dimension even when the endpoint rejects it");
        assertEquals(2048, ProviderKind.NVIDIA.embeddingDimensions(),
                "the model rejects any other dimension, and the pgvector column is sized from this");
    }

    @Test
    void explicitNativePrimaryBaseUrlIsHonoredAndInheritedByEmbedding() {
        String wiremock = "http://localhost:8089/v1";
        SmallRyeConfig config = new SmallRyeConfigBuilder()
                .withSources(new LlmKindConfigSourceFactory())
                // An explicit override (e.g. %test application.properties) out-ranks the factory.
                .withSources(new PropertiesConfigSource(
                        Map.of("LLM_KIND", "nvidia", PRIMARY_BASE_URL, wiremock),
                        "application.properties", OVERRIDE_SOURCE_ORDINAL))
                .build();

        assertEquals(wiremock, config.getConfigValue(PRIMARY_BASE_URL).getValue());
        assertEquals(wiremock, config.getConfigValue(EMBEDDING_BASE_URL).getValue());
    }

    @Test
    void friendlyLlmBaseUrlOverrideWins() {
        String localOllama = "http://localhost:11434/v1";
        SmallRyeConfig config = new SmallRyeConfigBuilder()
                .withSources(new LlmKindConfigSourceFactory())
                .withSources(new PropertiesConfigSource(
                        Map.of("LLM_KIND", "nvidia", "LLM_BASE_URL", localOllama),
                        "env", OVERRIDE_SOURCE_ORDINAL))
                .build();

        assertEquals(localOllama, config.getConfigValue(PRIMARY_BASE_URL).getValue());
    }

    private static final String PRIMARY_API_KEY = "quarkus.langchain4j.openai.\"primary\".api-key";
    private static final String PRIMARY_CHAT_MODEL = "quarkus.langchain4j.openai.\"primary\".chat-model.model-name";
    private static final String SECONDARY_BASE_URL = "quarkus.langchain4j.openai.\"secondary\".base-url";
    private static final String SECONDARY_API_KEY = "quarkus.langchain4j.openai.\"secondary\".api-key";
    private static final String SECONDARY_CHAT_MODEL = "quarkus.langchain4j.openai.\"secondary\".chat-model.model-name";
    private static final String SECONDARY_ENABLED = "qlawkus.model.secondary-enabled";
    private static final String SUPER = "nvidia/nemotron-3.5-super-vl-120b-a12b";
    private static final String QWEN = "qwen/qwen4-35b-a3b";

    private static SmallRyeConfig configWith(Map<String, String> overrides) {
        return new SmallRyeConfigBuilder()
                .addDefaultInterceptors()
                .withSources(new LlmKindConfigSourceFactory())
                .withSources(new PropertiesConfigSource(overrides, "env", OVERRIDE_SOURCE_ORDINAL))
                .build();
    }

    @Test
    void nvidiaKindUsesSuperAsPrimaryChatModel() {
        SmallRyeConfig config = configWith(Map.of("LLM_KIND", "nvidia"));

        assertEquals(SUPER, config.getConfigValue(PRIMARY_CHAT_MODEL).getValue());
    }

    @Test
    void nvidiaKindEnablesQwenAsSecondaryOnTheSameEndpointWithThePrimarysKey() {
        SmallRyeConfig config = configWith(Map.of("LLM_KIND", "nvidia", "LLM_API_KEY", "nvapi-secret"));

        assertEquals("true", config.getConfigValue(SECONDARY_ENABLED).getValue());
        assertEquals(QWEN, config.getConfigValue(SECONDARY_CHAT_MODEL).getValue());
        assertEquals(NVIDIA_BASE_URL, config.getConfigValue(SECONDARY_BASE_URL).getValue());
        assertEquals("nvapi-secret", config.getConfigValue(SECONDARY_API_KEY).getValue());
    }

    /**
     * The secondary key is a reference to the primary key property, not a copy: a key that reaches the
     * primary later and from a higher source (the keystore at ordinal 350 publishes the native
     * property) must reach the secondary too, with no second secret to store.
     */
    @Test
    void secondaryKeyFollowsTheNativePrimaryKeyFromAHigherSource() {
        SmallRyeConfig config = new SmallRyeConfigBuilder()
                .addDefaultInterceptors()
                .withSources(new LlmKindConfigSourceFactory())
                .withSources(new PropertiesConfigSource(
                        Map.of("LLM_KIND", "nvidia", "LLM_API_KEY", "from-env"), "env", OVERRIDE_SOURCE_ORDINAL))
                .withSources(new PropertiesConfigSource(
                        Map.of(PRIMARY_API_KEY, "from-keystore"), "keystore", 350))
                .build();

        assertEquals("from-keystore", config.getConfigValue(SECONDARY_API_KEY).getValue());
    }

    @Test
    void explicitSecondaryOverridesWinOverTheKindDefaults() {
        SmallRyeConfig config = configWith(Map.of(
                "LLM_KIND", "nvidia",
                "LLM_API_KEY", "nvapi-secret",
                "LLM_SECONDARY_CHAT_MODEL", "meta/llama-4-maverick",
                "LLM_SECONDARY_BASE_URL", "https://other.example/v1",
                "LLM_SECONDARY_API_KEY", "other-key"));

        assertEquals("meta/llama-4-maverick", config.getConfigValue(SECONDARY_CHAT_MODEL).getValue());
        assertEquals("https://other.example/v1", config.getConfigValue(SECONDARY_BASE_URL).getValue());
        assertEquals("other-key", config.getConfigValue(SECONDARY_API_KEY).getValue());
        assertEquals(SUPER, config.getConfigValue(PRIMARY_CHAT_MODEL).getValue(),
                "overriding the secondary must not touch the primary");
    }

    @Test
    void aKindWithoutASameProviderModelDisablesTheSecondaryTier() {
        SmallRyeConfig config = configWith(Map.of("LLM_KIND", "mistral", "LLM_API_KEY", "mistral-secret"));

        assertEquals("false", config.getConfigValue(SECONDARY_ENABLED).getValue());
        assertEquals("no-key", config.getConfigValue(SECONDARY_API_KEY).getValue(),
                "the primary provider's secret must never be attached to a disabled tier");
    }

    @Test
    void settingASecondaryModelEnablesTheTierForAKindWithoutOne() {
        SmallRyeConfig config = configWith(Map.of(
                "LLM_KIND", "mistral",
                "LLM_API_KEY", "mistral-secret",
                "LLM_SECONDARY_CHAT_MODEL", "mistral-small-latest"));

        assertEquals("true", config.getConfigValue(SECONDARY_ENABLED).getValue());
        assertEquals("mistral-small-latest", config.getConfigValue(SECONDARY_CHAT_MODEL).getValue());
    }

    @Test
    void localOllamaKeepsTheNativeFallbackUntouched() {
        SmallRyeConfig config = configWith(Map.of(
                "LLM_BASE_URL", "http://ollama:11434/v1",
                "LLM_API_KEY", "dummy"));

        assertEquals("false", config.getConfigValue(SECONDARY_ENABLED).getValue());
        assertNull(config.getConfigValue("quarkus.langchain4j.openai.\"fallback\".base-url").getValue(),
                "the Ollama fallback is native and must not be emitted as an OpenAI-compatible model");
    }

    @Test
    void ownerCompactionContextWindowFollowsProviderKindAndHonorsPrimaryOverride() {
        SmallRyeConfig nvidiaConfig = configWith(Map.of("LLM_KIND", "nvidia"));
        assertEquals(String.valueOf(ProviderKind.NVIDIA.contextWindow()),
                nvidiaConfig.getConfigValue(LlmKindConfigSourceFactory.OWNER_CONTEXT_WINDOW_KEY).getValue());

        SmallRyeConfig openaiConfig = configWith(Map.of("LLM_KIND", "openai"));
        assertEquals(String.valueOf(ProviderKind.OPENAI.contextWindow()),
                openaiConfig.getConfigValue(LlmKindConfigSourceFactory.OWNER_CONTEXT_WINDOW_KEY).getValue());

        SmallRyeConfig primaryOverride = configWith(Map.of(
                "LLM_KIND", "nvidia",
                "qlawkus.model.context-window.primary", "65536"));
        assertEquals("65536",
                primaryOverride.getConfigValue(LlmKindConfigSourceFactory.OWNER_CONTEXT_WINDOW_KEY).getValue());

        SmallRyeConfig explicitProfileOverride = configWith(Map.of(
                "LLM_KIND", "nvidia",
                "qlawkus.model.context-window.primary", "65536",
                LlmKindConfigSourceFactory.OWNER_CONTEXT_WINDOW_KEY, "48000"));
        assertEquals("48000",
                explicitProfileOverride.getConfigValue(LlmKindConfigSourceFactory.OWNER_CONTEXT_WINDOW_KEY).getValue());
    }

    private static final String EMBEDDING_MODEL = "qlawkus.embedding.model-name";
    private static final String EMBEDDING_API_KEY = "qlawkus.embedding.api-key";
    private static final String EMBEDDING_SIZE = "qlawkus.embedding.vector-size";

    /** The setup wizard offers every kind, so none of them may keep the application from starting. */
    @ParameterizedTest
    @EnumSource(ProviderKind.class)
    void everyKindResolvesWithNothingElseSet(ProviderKind kind) {
        SmallRyeConfig config = configWith(Map.of("LLM_KIND", kind.name(), "LLM_API_KEY", "chat-secret"));

        for (String key : List.of(EMBEDDING_BASE_URL, EMBEDDING_MODEL, EMBEDDING_API_KEY, EMBEDDING_SIZE)) {
            assertNotNull(config.getConfigValue(key).getValue(), key);
        }
    }

    @Test
    void aKindWithoutEmbeddingsUsesTheLocalOllamaAndKeepsItsKeyToItself() {
        SmallRyeConfig config = configWith(Map.of("LLM_KIND", "groq", "LLM_API_KEY", "chat-secret"));

        assertEquals("http://localhost:11434/v1", config.getConfigValue(EMBEDDING_BASE_URL).getValue());
        assertEquals("mxbai-embed-large", config.getConfigValue(EMBEDDING_MODEL).getValue());
        assertEquals("1024", config.getConfigValue(EMBEDDING_SIZE).getValue());
        assertEquals("no-key", config.getConfigValue(EMBEDDING_API_KEY).getValue());
        assertNull(config.getConfigValue("qlawkus.embedding.dimensions").getValue());
        assertEquals("chat-secret", config.getConfigValue(PRIMARY_API_KEY).getValue());
    }

    @Test
    void theLocalEmbeddingsFollowTheOllamaOfTheFallbackTier() {
        SmallRyeConfig config = configWith(Map.of("LLM_KIND", "xai",
                "quarkus.langchain4j.ollama.\"fallback\".base-url", "http://ollama:11434/",
                "quarkus.langchain4j.ollama.\"fallback\".embedding-model.model-name", "bge-m3",
                "EMBEDDING_DIMENSION", "768"));

        assertEquals("http://ollama:11434/v1", config.getConfigValue(EMBEDDING_BASE_URL).getValue());
        assertEquals("bge-m3", config.getConfigValue(EMBEDDING_MODEL).getValue());
        assertEquals("768", config.getConfigValue(EMBEDDING_SIZE).getValue());
    }

    /** The way {@code application.properties} ties the documented variables to the keys of the fallback tier. */
    @Test
    void theLocalEmbeddingsReadTheVariablesOfTheFallbackTierThroughTheProperties() {
        SmallRyeConfig config = configWith(Map.of("LLM_KIND", "groq",
                "OLLAMA_FALLBACK_BASE_URL", "http://ollama:11434",
                "OLLAMA_FALLBACK_EMBEDDING_MODEL", "bge-m3",
                "quarkus.langchain4j.ollama.\"fallback\".base-url", "${OLLAMA_FALLBACK_BASE_URL:http://localhost:11434}",
                "quarkus.langchain4j.ollama.\"fallback\".embedding-model.model-name",
                "${OLLAMA_FALLBACK_EMBEDDING_MODEL:mxbai-embed-large}"));

        assertEquals("http://ollama:11434/v1", config.getConfigValue(EMBEDDING_BASE_URL).getValue());
        assertEquals("bge-m3", config.getConfigValue(EMBEDDING_MODEL).getValue());
    }

    @Test
    void theLocalEmbeddingsReadTheVariablesOfTheFallbackTierWithoutTheProperties() {
        SmallRyeConfig config = configWith(Map.of("LLM_KIND", "groq",
                "OLLAMA_FALLBACK_BASE_URL", "http://ollama:11434",
                "OLLAMA_FALLBACK_EMBEDDING_MODEL", "bge-m3"));

        assertEquals("http://ollama:11434/v1", config.getConfigValue(EMBEDDING_BASE_URL).getValue());
        assertEquals("bge-m3", config.getConfigValue(EMBEDDING_MODEL).getValue());
    }

    @Test
    void anEmbeddingKindWinsOverTheLocalOllama() {
        SmallRyeConfig config = configWith(Map.of("LLM_KIND", "openrouter", "LLM_EMBEDDING_KIND", "nvidia",
                "LLM_EMBEDDING_API_KEY", "embedding-secret"));

        assertEquals(NVIDIA_BASE_URL, config.getConfigValue(EMBEDDING_BASE_URL).getValue());
        assertEquals("nvidia/nemotron-3.5-embed-1b", config.getConfigValue(EMBEDDING_MODEL).getValue());
        assertEquals("embedding-secret", config.getConfigValue(EMBEDDING_API_KEY).getValue());
    }

    @Test
    void anthropicKindEmitsAnthropicKeysAndDisablesOpenAiWhenModuleIsPresent() {
        SmallRyeConfig config = configWith(new LlmKindConfigSourceFactory(true), Map.of(
                "LLM_KIND", "anthropic",
                "LLM_API_KEY", "anthropic-secret",
                "quarkus.langchain4j.openai.\"primary\".api-key", "old-openai-key"));

        assertEquals("true",
                config.getConfigValue("quarkus.langchain4j.anthropic.\"anthropic-primary\".enable-integration")
                        .getValue());
        assertEquals("https://api.anthropic.com/v1/",
                config.getConfigValue("quarkus.langchain4j.anthropic.\"anthropic-primary\".base-url").getValue());
        assertEquals("anthropic-secret",
                config.getConfigValue("quarkus.langchain4j.anthropic.\"anthropic-primary\".api-key").getValue());
        assertEquals("claude-sonnet-5-6",
                config.getConfigValue("quarkus.langchain4j.anthropic.\"anthropic-primary\".chat-model.model-name")
                        .getValue());
        assertEquals("true",
                config.getConfigValue("quarkus.langchain4j.anthropic.\"anthropic-secondary\".enable-integration")
                        .getValue());
        assertEquals("claude-haiku-5-5",
                config.getConfigValue("quarkus.langchain4j.anthropic.\"anthropic-secondary\".chat-model.model-name")
                        .getValue());
        assertEquals("anthropic-secret",
                config.getConfigValue("quarkus.langchain4j.anthropic.\"anthropic-secondary\".api-key").getValue());
        assertEquals("true", config.getConfigValue(SECONDARY_ENABLED).getValue());
        assertEquals("false",
                config.getConfigValue("quarkus.langchain4j.openai.\"primary\".enable-integration").getValue());
        assertEquals("false",
                config.getConfigValue("quarkus.langchain4j.openai.\"secondary\".enable-integration").getValue());
        assertEquals("200000",
                config.getConfigValue(LlmKindConfigSourceFactory.OWNER_CONTEXT_WINDOW_KEY).getValue());
        assertEquals("http://localhost:11434/v1", config.getConfigValue(EMBEDDING_BASE_URL).getValue());
        assertEquals("no-key", config.getConfigValue(EMBEDDING_API_KEY).getValue());
    }

    @Test
    void anthropicKindDoesNotReuseOpenAiKeyOrEmitNativeAnthropicKeysWhenAbsent() {
        SmallRyeConfig config = configWith(new LlmKindConfigSourceFactory(false), Map.of(
                "LLM_KIND", "anthropic",
                "quarkus.langchain4j.openai.\"primary\".api-key", "old-openai-key"));

        assertEquals("false",
                config.getConfigValue("quarkus.langchain4j.openai.\"primary\".enable-integration").getValue());
        assertEquals("false",
                config.getConfigValue("quarkus.langchain4j.openai.\"secondary\".enable-integration").getValue());
        assertNull(config.getConfigValue("quarkus.langchain4j.anthropic.\"anthropic-primary\".api-key").getValue());
        assertNull(config.getConfigValue("quarkus.langchain4j.anthropic.\"anthropic-primary\".base-url").getValue());
        assertEquals("http://localhost:11434/v1", config.getConfigValue(EMBEDDING_BASE_URL).getValue());
        assertEquals("no-key", config.getConfigValue(EMBEDDING_API_KEY).getValue());
    }

    @Test
    void nonAnthropicKindDisablesAnthropicWhenModuleIsPresentAndKeepsOpenAiKeysUnchanged() {
        SmallRyeConfig withoutModule = configWith(new LlmKindConfigSourceFactory(false),
                Map.of("LLM_KIND", "nvidia", "LLM_API_KEY", "nv-secret"));
        SmallRyeConfig withModule = configWith(new LlmKindConfigSourceFactory(true),
                Map.of("LLM_KIND", "nvidia", "LLM_API_KEY", "nv-secret"));

        for (String key : List.of(PRIMARY_BASE_URL, PRIMARY_API_KEY, PRIMARY_CHAT_MODEL,
                SECONDARY_BASE_URL, SECONDARY_API_KEY, SECONDARY_CHAT_MODEL, SECONDARY_ENABLED,
                EMBEDDING_BASE_URL, EMBEDDING_API_KEY, EMBEDDING_MODEL, EMBEDDING_SIZE,
                LlmKindConfigSourceFactory.OWNER_CONTEXT_WINDOW_KEY)) {
            assertEquals(withoutModule.getConfigValue(key).getValue(), withModule.getConfigValue(key).getValue(), key);
        }
        assertNull(withoutModule
                .getConfigValue("quarkus.langchain4j.anthropic.\"anthropic-primary\".enable-integration").getValue());
        assertEquals("false", withModule
                .getConfigValue("quarkus.langchain4j.anthropic.\"anthropic-primary\".enable-integration").getValue());
        assertEquals("false", withModule
                .getConfigValue("quarkus.langchain4j.anthropic.\"anthropic-secondary\".enable-integration").getValue());
    }

    @Test
    void anthropicChatKeyNeverGoesToAnotherProvidersEmbeddingEndpoint() {
        SmallRyeConfig config = configWith(new LlmKindConfigSourceFactory(true), Map.of(
                "LLM_KIND", "anthropic",
                "LLM_API_KEY", "anthropic-secret",
                "LLM_EMBEDDING_KIND", "openai"));

        assertEquals("no-key", config.getConfigValue(EMBEDDING_API_KEY).getValue());
        assertEquals("https://api.openai.com/v1/", config.getConfigValue(EMBEDDING_BASE_URL).getValue());
        assertEquals("anthropic-secret",
                config.getConfigValue("quarkus.langchain4j.anthropic.\"anthropic-primary\".api-key").getValue());
    }

    @Test
    void anthropicSecondaryKeyFollowsNativeAnthropicPrimaryKeyFromKeystore() {
        SmallRyeConfig config = new SmallRyeConfigBuilder()
                .addDefaultInterceptors()
                .withSources(new LlmKindConfigSourceFactory(true))
                .withSources(new PropertiesConfigSource(Map.of("LLM_KIND", "anthropic"), "env", OVERRIDE_SOURCE_ORDINAL))
                .withSources(new PropertiesConfigSource(Map.of(
                        "quarkus.langchain4j.anthropic.\"anthropic-primary\".api-key", "stored-anthropic-key"),
                        "keystore", 350))
                .build();

        assertEquals("stored-anthropic-key",
                config.getConfigValue("quarkus.langchain4j.anthropic.\"anthropic-secondary\".api-key").getValue());
    }

    private static SmallRyeConfig configWith(LlmKindConfigSourceFactory factory, Map<String, String> overrides) {
        return new SmallRyeConfigBuilder()
                .addDefaultInterceptors()
                .withSources(factory)
                .withSources(new PropertiesConfigSource(overrides, "env", OVERRIDE_SOURCE_ORDINAL))
                .build();
    }
}

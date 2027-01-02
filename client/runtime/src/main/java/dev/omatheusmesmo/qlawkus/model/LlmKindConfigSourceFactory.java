package dev.omatheusmesmo.qlawkus.model;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

import org.eclipse.microprofile.config.spi.ConfigSource;

import dev.omatheusmesmo.qlawkus.secrets.KeystoreSecretConfigSourceFactory;
import io.smallrye.config.ConfigSourceContext;
import io.smallrye.config.ConfigSourceFactory;
import io.smallrye.config.ConfigValue;
import io.smallrye.config.PropertiesConfigSource;

/**
 * The single place that knows what a {@code kind} is. Resolves {@code qlawkus.openai.kind} (and the
 * optional {@code qlawkus.openai.embedding.kind}) plus any {@code LLM_*} overrides into the concrete
 * config keys that the rest of the system reads as dumb consumers:
 *
 * <ul>
 * <li>{@code quarkus.langchain4j.openai."primary".{base-url,api-key,chat-model.model-name}}:
 * consumed by the quarkus-langchain4j openai extension to build the chat model.</li>
 * <li>{@code quarkus.langchain4j.openai."secondary".{base-url,api-key,chat-model.model-name}} and
 * {@code qlawkus.model.secondary-enabled}: the same-provider chat tier, see {@link #emitSecondaryChat}.</li>
 * <li>{@code qlawkus.embedding.{base-url,api-key,model-name,dimensions,input-type}} —
 * consumed by {@link PrimaryEmbeddingModelProducer}.</li>
 * <li>{@code quarkus.langchain4j.pgvector.dimension} — consumed by the pgvector store.</li>
 * </ul>
 *
 * <p>
 * Precedence (high to low): an explicit {@code quarkus.langchain4j.*} value (e.g. via env) wins
 * over this source (low ordinal); the friendly {@code LLM_*} override wins over the kind default;
 * the kind default fills the rest.
 */
public class LlmKindConfigSourceFactory implements ConfigSourceFactory {

    public static final String OWNER_CONTEXT_WINDOW_KEY = "quarkus.langchain4j.compaction.profiles.\"owner\".budget.context-window";

    private static final int ORDINAL = 90;
    private static final String NO_KEY_PLACEHOLDER = "no-key";
    private static final String LOCAL_URL_KEY = "quarkus.langchain4j.ollama.\"fallback\".base-url";
    private static final String LOCAL_URL = "http://localhost:11434";
    private static final String LOCAL_EMBEDDING_MODEL_KEY = "quarkus.langchain4j.ollama.\"fallback\".embedding-model.model-name";
    private static final String LOCAL_EMBEDDING_MODEL = "mxbai-embed-large";
    private static final int LOCAL_EMBEDDING_DIMENSIONS = 1024;
    private static final String PRIMARY_API_KEY_REFERENCE = "${quarkus.langchain4j.openai.\"primary\".api-key}";
    private static final String ANTHROPIC_PRIMARY_API_KEY = "quarkus.langchain4j.anthropic.\"anthropic-primary\".api-key";
    private static final String ANTHROPIC_PRIMARY_API_KEY_REFERENCE = "${" + ANTHROPIC_PRIMARY_API_KEY + "}";
    private static final String ANTHROPIC_PRIMARY_BASE_URL = "quarkus.langchain4j.anthropic.\"anthropic-primary\".base-url";
    private static final String ANTHROPIC_PRIMARY_MODEL = "quarkus.langchain4j.anthropic.\"anthropic-primary\".chat-model.model-name";
    private static final String ANTHROPIC_PRIMARY_ENABLED = "quarkus.langchain4j.anthropic.\"anthropic-primary\".enable-integration";
    private static final String ANTHROPIC_SECONDARY_API_KEY = "quarkus.langchain4j.anthropic.\"anthropic-secondary\".api-key";
    private static final String ANTHROPIC_SECONDARY_BASE_URL = "quarkus.langchain4j.anthropic.\"anthropic-secondary\".base-url";
    private static final String ANTHROPIC_SECONDARY_MODEL = "quarkus.langchain4j.anthropic.\"anthropic-secondary\".chat-model.model-name";
    private static final String ANTHROPIC_SECONDARY_ENABLED = "quarkus.langchain4j.anthropic.\"anthropic-secondary\".enable-integration";
    private static final String OPENAI_PRIMARY_ENABLED = "quarkus.langchain4j.openai.\"primary\".enable-integration";
    private static final String OPENAI_SECONDARY_ENABLED = "quarkus.langchain4j.openai.\"secondary\".enable-integration";

    /**
     * Whether the qlawkus-cognition-pgvector extension is on the classpath. Gates emitting the
     * pgvector table dimension so a markdown-only, database-free build does not feed config to an
     * absent extension.
     */
    private static final boolean PGVECTOR_PRESENT = isClassPresent(
            "io.quarkiverse.langchain4j.pgvector.PgVectorEmbeddingStore");

    private static final boolean ANTHROPIC_PRESENT = isClassPresent(
            "dev.omatheusmesmo.qlawkus.model.anthropic.AnthropicTierSource");

    private final boolean anthropicPresent;

    public LlmKindConfigSourceFactory() {
        this(ANTHROPIC_PRESENT);
    }

    LlmKindConfigSourceFactory(boolean anthropicPresent) {
        this.anthropicPresent = anthropicPresent;
    }

    private static boolean isClassPresent(String className) {
        try {
            Class.forName(className, false, Thread.currentThread().getContextClassLoader());
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    @Override
    public Iterable<ConfigSource> getConfigSources(ConfigSourceContext plainContext) {
        ConfigSourceContext context = KeystoreSecretConfigSourceFactory.withStoredSecrets(plainContext);
        ProviderKind kind = ProviderKind.of(value(context, "openai", "qlawkus.openai.kind", "LLM_KIND"));

        // Overrides use the friendly LLM_* env alias or an explicitly-set native quarkus-langchain4j
        // key (so the embedding can inherit an explicit primary base-url/api-key). "Explicitly-set" is
        // the crux: value() only honors a key whose winning source out-ranks this one (ordinal > 90),
        // so the openai extension's @WithDefault (base-url "https://api.openai.com/v1/", at the
        // lowest ordinal) is NOT read back here. Reading it would shadow the selected kind's default
        // and silently route a non-OpenAI provider (NVIDIA, mistral, ...) to the OpenAI endpoint.
        // "dummy" is the project-wide "no real key" sentinel (see QlawkusTestUtils#usesLLM), but the
        // quarkus-langchain4j openai extension treats a "dummy" api-key as unset and fails to start.
        // Map it (and a missing key) to a harmless placeholder so the app boots keyless (LLM off).
        boolean anthropic = kind == ProviderKind.ANTHROPIC;
        String apiKey = value(context, NO_KEY_PLACEHOLDER,
                "LLM_API_KEY", anthropic ? ANTHROPIC_PRIMARY_API_KEY : "quarkus.langchain4j.openai.\"primary\".api-key");
        if ("dummy".equals(apiKey)) {
            apiKey = NO_KEY_PLACEHOLDER;
        }
        String baseUrl = value(context, kind.baseUrl(),
                "LLM_BASE_URL", anthropic ? ANTHROPIC_PRIMARY_BASE_URL : "quarkus.langchain4j.openai.\"primary\".base-url");
        String chatModel = value(context, null, "LLM_CHAT_MODEL");
        if (chatModel == null) {
            chatModel = kind.chatModel().orElseThrow(() -> new IllegalArgumentException(
                    "Provider kind '%s' has no default chat model; set LLM_CHAT_MODEL.".formatted(kind)));
        }

        ProviderKind embKind = ProviderKind.of(
                value(context, kind.name(), "qlawkus.openai.embedding.kind", "LLM_EMBEDDING_KIND"));
        // Note: we do NOT read the native quarkus embedding-model.model-name here — it carries the
        // extension's @WithDefault ("text-embedding-ada-002"), which would shadow the kind default.
        // Override the embedding model via LLM_EMBEDDING_MODEL.
        String embModel = value(context, null, "LLM_EMBEDDING_MODEL");
        boolean localEmbeddings = embModel == null && !embKind.hasEmbeddings();
        if (embModel == null) {
            embModel = embKind.embeddingModel().orElseGet(
                    () -> value(context, LOCAL_EMBEDDING_MODEL, LOCAL_EMBEDDING_MODEL_KEY,
                            "OLLAMA_FALLBACK_EMBEDDING_MODEL"));
        }
        boolean reuseChatKey = !localEmbeddings && embKind == kind;
        String embApiKey = value(context, reuseChatKey ? apiKey : NO_KEY_PLACEHOLDER, "LLM_EMBEDDING_API_KEY");
        String embBaseUrlDefault = embKind == kind ? baseUrl : embKind.baseUrl();
        String embBaseUrl = value(context, localEmbeddings ? localEmbeddingUrl(context) : embBaseUrlDefault,
                "LLM_EMBEDDING_BASE_URL");

        int knownDimensions = localEmbeddings ? LOCAL_EMBEDDING_DIMENSIONS : embKind.embeddingDimensions();
        String embDims = value(context, knownDimensions > 0 ? String.valueOf(knownDimensions) : null,
                "EMBEDDING_DIMENSION");
        if (embDims == null) {
            throw new IllegalArgumentException(
                    "Embedding dimension is unknown for kind '%s'; set EMBEDDING_DIMENSION.".formatted(embKind));
        }
        Map<String, String> emitted = new HashMap<>();
        if (anthropic) {
            emitted.put(OPENAI_PRIMARY_ENABLED, "false");
            emitted.put(OPENAI_SECONDARY_ENABLED, "false");
            if (anthropicPresent) {
                emitAnthropicChat(context, kind, baseUrl, apiKey, chatModel, emitted);
            }
        } else {
            emitSecondaryChat(context, kind, baseUrl, chatModel, emitted);
            emitted.put("quarkus.langchain4j.openai.\"primary\".base-url", baseUrl);
            emitted.put("quarkus.langchain4j.openai.\"primary\".api-key", apiKey);
            emitted.put("quarkus.langchain4j.openai.\"primary\".chat-model.model-name", chatModel);
            if (anthropicPresent) {
                emitted.put(ANTHROPIC_PRIMARY_ENABLED, "false");
                emitted.put(ANTHROPIC_SECONDARY_ENABLED, "false");
            }
        }
        emitted.put(OWNER_CONTEXT_WINDOW_KEY, resolveOwnerContextWindow(context, kind));
        emitted.put("qlawkus.embedding.base-url", embBaseUrl);
        emitted.put("qlawkus.embedding.api-key", embApiKey);
        emitted.put("qlawkus.embedding.model-name", embModel);
        // pgvector table dimension is only emitted when the qlawkus-cognition-pgvector extension is on
        // the classpath; a markdown-only (database-free) build has no pgvector config to feed, so
        // skipping it avoids an "unrecognized configuration key" warning at boot. The OpenAI
        // `dimensions` request param below is separate: only sent for providers that accept it
        // (Matryoshka) — sending it to NVIDIA/mistral/ollama errors.
        if (PGVECTOR_PRESENT) {
            emitted.put("quarkus.langchain4j.pgvector.dimension", embDims);
        }
        // Markdown needs the expected length without probing the provider on an offline boot.
        emitted.put("qlawkus.embedding.vector-size", embKind.sendsDimensionsParam()
                ? "${qlawkus.embedding.dimensions}"
                : embDims);
        if (embKind.sendsDimensionsParam()) {
            emitted.put("qlawkus.embedding.dimensions", embDims);
        }
        embKind.embeddingInputType().ifPresent(type -> emitted.put("qlawkus.embedding.input-type", type));

        return List.of(new PropertiesConfigSource(emitted, "qlawkus-llm-kind", ORDINAL));
    }

    /**
     * The OpenAI-compatible endpoint of the Ollama that serves the fallback tier. It serves the embeddings of a kind
     * that has none, because this source runs before anything else: failing here would also take down the console
     * where the owner chose that kind.
     */
    private static String localEmbeddingUrl(ConfigSourceContext context) {
        String url = value(context, LOCAL_URL, LOCAL_URL_KEY, "OLLAMA_FALLBACK_BASE_URL").strip();
        return (url.endsWith("/") ? url.substring(0, url.length() - 1) : url) + "/v1";
    }

    /**
     * Emits the same-provider secondary chat tier, the model tried after the primary and before the
     * Ollama fallback. A kind that declares a {@link ProviderKind#secondaryChatModel()} enables it on the
     * primary's endpoint with the primary's key by reference, so a key stored once reaches both. A kind
     * without one leaves it disabled and the chain is primary then Ollama; the bean is still emitted
     * (pointing at the primary's endpoint, never called) because the provider is fixed at build time and
     * the kind is only known at runtime. Setting {@code LLM_SECONDARY_CHAT_MODEL} enables it for any kind.
     */
    private static void emitSecondaryChat(ConfigSourceContext context, ProviderKind kind, String primaryBaseUrl,
            String primaryChatModel, Map<String, String> emitted) {
        String model = value(context, kind.secondaryChatModel().orElse(null), "LLM_SECONDARY_CHAT_MODEL");
        boolean enabled = model != null;
        String baseUrl = enabled ? value(context, primaryBaseUrl, "LLM_SECONDARY_BASE_URL") : primaryBaseUrl;
        String apiKey = enabled
                ? value(context, PRIMARY_API_KEY_REFERENCE, "LLM_SECONDARY_API_KEY")
                : NO_KEY_PLACEHOLDER;
        emitted.put("quarkus.langchain4j.openai.\"secondary\".base-url", baseUrl);
        emitted.put("quarkus.langchain4j.openai.\"secondary\".api-key", apiKey);
        emitted.put("quarkus.langchain4j.openai.\"secondary\".chat-model.model-name",
                enabled ? model : primaryChatModel);
        emitted.put("qlawkus.model.secondary-enabled", String.valueOf(enabled));
    }

    private static void emitAnthropicChat(ConfigSourceContext context, ProviderKind kind, String primaryBaseUrl,
            String primaryApiKey, String primaryChatModel, Map<String, String> emitted) {
        String model = value(context, kind.secondaryChatModel().orElse(null), "LLM_SECONDARY_CHAT_MODEL");
        boolean enabled = model != null;
        String baseUrl = enabled ? value(context, primaryBaseUrl, "LLM_SECONDARY_BASE_URL") : primaryBaseUrl;
        String apiKey = enabled
                ? value(context, ANTHROPIC_PRIMARY_API_KEY_REFERENCE, "LLM_SECONDARY_API_KEY")
                : NO_KEY_PLACEHOLDER;
        emitted.put(ANTHROPIC_PRIMARY_ENABLED, "true");
        emitted.put(ANTHROPIC_PRIMARY_BASE_URL, primaryBaseUrl);
        emitted.put(ANTHROPIC_PRIMARY_API_KEY, primaryApiKey);
        emitted.put(ANTHROPIC_PRIMARY_MODEL, primaryChatModel);
        emitted.put(ANTHROPIC_SECONDARY_ENABLED, String.valueOf(enabled));
        emitted.put(ANTHROPIC_SECONDARY_BASE_URL, baseUrl);
        emitted.put(ANTHROPIC_SECONDARY_API_KEY, apiKey);
        emitted.put(ANTHROPIC_SECONDARY_MODEL, enabled ? model : primaryChatModel);
        emitted.put("qlawkus.model.secondary-enabled", String.valueOf(enabled));
    }

    private static String resolveOwnerContextWindow(ConfigSourceContext context, ProviderKind kind) {
        String primaryWindow = value(context, null, "qlawkus.model.context-window.primary");
        if (primaryWindow != null) {
            return primaryWindow.trim();
        }
        String primaryProvider = value(context, null, "quarkus.langchain4j.\"primary\".chat-model.provider");
        if ("ollama".equalsIgnoreCase(primaryProvider)) {
            String ollamaWindow = value(context, null,
                    "quarkus.langchain4j.ollama.\"primary\".chat-model.model-options.num-ctx");
            if (ollamaWindow != null) {
                return ollamaWindow.trim();
            }
        }
        return String.valueOf(kind.contextWindow());
    }

    /**
     * Runs below application.properties/env so an explicit {@code quarkus.langchain4j.*} value still wins.
     */
    @Override
    public OptionalInt getPriority() {
        return OptionalInt.of(ORDINAL);
    }

    /**
     * Returns the first key whose value is set by a source that out-ranks this factory (ordinal &gt;
     * {@link #ORDINAL}) - i.e. an explicit override (env, application.properties) rather than another
     * extension's {@code @WithDefault}. Values originating from the lowest-ordinal default sources are
     * ignored so the caller falls back to the kind default instead of echoing, say, the openai
     * extension's default base-url. Mirrors the precedence promised in the class javadoc.
     */
    private static String value(ConfigSourceContext context, String fallback, String... keys) {
        for (String key : keys) {
            ConfigValue configValue = context.getValue(key);
            if (configValue != null && configValue.getValue() != null && !configValue.getValue().isBlank()
                    && configValue.getConfigSourceOrdinal() > ORDINAL) {
                return configValue.getValue();
            }
        }
        return fallback;
    }
}

package dev.omatheusmesmo.qlawkus.model;

import java.util.Optional;

/**
 * Built-in profiles for OpenAI-compatible LLM providers, selected via {@code qlawkus.llm.kind}
 * (and optionally {@code qlawkus.llm.embedding.kind}), in the spirit of {@code quarkus.datasource.db-kind}.
 *
 * <p>
 * Each kind is pure data: a base URL plus opinionated, current defaults for the chat and embedding
 * models. Every field is overridable through the {@code LLM_*} environment variables, so these defaults
 * only fill the blanks. All kinds map onto the single {@code quarkus-langchain4j-openai} extension;
 * Ollama is intentionally absent as a kind (it has its own provider namespace); it is the local last
 * resort behind the primary and, for a kind with a {@link #secondaryChatModel()}, the secondary.
 *
 * <p>
 * Chat model names move fast and are meant to be refreshed here periodically; they are always
 * overridable via {@code LLM_CHAT_MODEL} (and {@code LLM_SECONDARY_CHAT_MODEL} for the secondary).
 * The NVIDIA default is {@code nvidia/nemotron-3.5-super-vl-120b-a12b}, with
 * {@code qwen/qwen4-35b-a3b} as the secondary tier on the same endpoint and key, ahead
 * of the Ollama fallback. NIM stops serving a model with little notice: {@code z-ai/glm-5.3} went on
 * 2026-10-28, and its successor {@code nvidia/nemotron-3-ultra-550b-a55b} answered 404 on 2026-12-24 while still
 * listed. Measured against NIM that day on eight multi-step tool tasks, three runs each: Super finished
 * 24 of 24 at a median of 9 seconds a task and answered 40 requests in a minute with none refused;
 * Qwen also finished 24 but took 16 seconds and had 10 of 40 refused, which is why it comes second.
 * {@code nvidia/nemotron-3.5-lightning-30b-a3b}, the secondary before it, had none refused but finished 18,
 * and it acted on instructions written inside a web page although the page is marked as data; Super and Qwen
 * did not. A tier that answers whenever the primary fails has to be one that resists that.
 * The larger candidates (Kimi K3.1 Pro, Step 5, GLM 5.3 Flash, MiniMax M3.1 Flash) gave no answer within
 * 90 seconds. Embedding
 * model/dimension/input-type are stable per provider, but not forever: NVIDIA retired {@code nv-embedqa-e5-v5} on 2026-08-25,
 * and its successor
 * {@code nemotron-3-embed-1b} only produced 2048 dimensions and was itself retired on 2026-11-23 (#527),
 * replaced here by {@code nemotron-3.5-embed-1b}, also 2048. A dimension or model change re-embeds what
 * was stored: the pgvector column is re-sized and cleared at the next boot ({@code R__embedding_dimension})
 * and {@code EmbeddingBackfill} rebuilds the vectors.
 */
public enum ProviderKind {

    // sendsDimensionsParam: only OpenAI's text-embedding-3-* accept the `dimensions` request param
    // (Matryoshka reduction). Native-dimension models (NVIDIA nemotron-embed, mistral-embed, ollama mxbai)
    // REJECT it, so it must not be sent for them.
    OPENAI("https://api.openai.com/v1/", "gpt-5-mini", null, "text-embedding-3-large", 1024, null, true, 128_000),
    NVIDIA("https://integrate.api.nvidia.com/v1", "nvidia/nemotron-3.5-super-vl-120b-a12b",
            "qwen/qwen4-35b-a3b",
            "nvidia/nemotron-3.5-embed-1b", 2048, "passage", false, 131_072),
    DEEPSEEK("https://api.deepseek.com", "deepseek-v4-flash", null, "deepseek-embed", 1024, null, false, 128_000),
    MISTRAL("https://api.mistral.ai/v1", "mistral-large-latest", null, "mistral-embed", 1024, null, false, 128_000),
    GROQ("https://api.groq.com/openai/v1", "qwen/qwen3.6-27b", null, null, 0, null, false, 131_072),
    XAI("https://api.x.ai/v1", "grok-4.3", null, null, 0, null, false, 256_000),
    OPENROUTER("https://openrouter.ai/api/v1", "openrouter/owl-alpha", null, null, 0, null, false, 128_000),
    ANTHROPIC("https://api.anthropic.com/v1/", "claude-sonnet-5-6", "claude-haiku-5-5",
            null, 0, null, false, 200_000);

    private final String baseUrl;
    private final String chatModel;
    private final String secondaryChatModel;
    private final String embeddingModel;
    private final int embeddingDimensions;
    private final String embeddingInputType;
    private final boolean sendsDimensionsParam;
    private final int contextWindow;

    ProviderKind(String baseUrl, String chatModel, String secondaryChatModel, String embeddingModel,
            int embeddingDimensions, String embeddingInputType, boolean sendsDimensionsParam, int contextWindow) {
        this.baseUrl = baseUrl;
        this.chatModel = chatModel;
        this.secondaryChatModel = secondaryChatModel;
        this.embeddingModel = embeddingModel;
        this.embeddingDimensions = embeddingDimensions;
        this.embeddingInputType = embeddingInputType;
        this.sendsDimensionsParam = sendsDimensionsParam;
        this.contextWindow = contextWindow;
    }

    /**
     * Default context window (in tokens) assumed for this provider's primary chat model when
     * {@code qlawkus.model.context-window.primary} is unset.
     */
    public int contextWindow() {
        return contextWindow;
    }

    /**
     * Whether this provider accepts the OpenAI {@code dimensions} request parameter. Only true for
     * OpenAI text-embedding-3-* (Matryoshka). Native-dimension providers reject it.
     */
    public boolean sendsDimensionsParam() {
        return sendsDimensionsParam;
    }

    public String baseUrl() {
        return baseUrl;
    }

    public Optional<String> chatModel() {
        return Optional.ofNullable(chatModel);
    }

    /**
     * The chat model that takes over on the same endpoint and with the same key when the primary is
     * abandoned (retries exhausted, breaker open, bulkhead rejection). Absent for a kind with no
     * sensible same-provider model, which leaves the chain at primary then Ollama.
     */
    public Optional<String> secondaryChatModel() {
        return Optional.ofNullable(secondaryChatModel);
    }

    public Optional<String> embeddingModel() {
        return Optional.ofNullable(embeddingModel);
    }

    public int embeddingDimensions() {
        return embeddingDimensions;
    }

    /**
     * Provider-specific embedding request parameter (NVIDIA's {@code input_type}), expressed via
     * langchain4j {@code customParameters} since the quarkus-langchain4j openai config cannot.
     */
    public Optional<String> embeddingInputType() {
        return Optional.ofNullable(embeddingInputType);
    }

    public boolean hasEmbeddings() {
        return embeddingModel != null;
    }

    /**
     * Resolves a kind by name, case-insensitively.
     *
     * @throws IllegalArgumentException if no kind matches, listing the valid ones
     */
    public static ProviderKind of(String name) {
        for (ProviderKind kind : values()) {
            if (kind.name().equalsIgnoreCase(name)) {
                return kind;
            }
        }
        throw new IllegalArgumentException(
                "Unknown qlawkus.llm.kind '%s'. Valid kinds: %s".formatted(name, java.util.Arrays.toString(values())));
    }
}

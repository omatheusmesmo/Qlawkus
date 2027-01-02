package dev.omatheusmesmo.qlawkus.model;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import io.quarkiverse.langchain4j.ModelName;

/**
 * The OpenAI compatible client, which OpenAI compatible {@link ProviderKind} values use, plus the Ollama fallback
 * that all kinds share. Models are resolved lazily through {@link Instance} so {@link #kind()} never builds one.
 */
@ApplicationScoped
public class OpenAiTierSource implements TierSource {

    private final Instance<ChatModel> primary;
    private final Instance<ChatModel> secondary;
    private final Instance<ChatModel> fallback;
    private final Instance<StreamingChatModel> streamingPrimary;
    private final Instance<StreamingChatModel> streamingSecondary;
    private final Instance<StreamingChatModel> streamingFallback;

    @Inject
    public OpenAiTierSource(@ModelName("primary") Instance<ChatModel> primary,
            @ModelName("secondary") Instance<ChatModel> secondary,
            @ModelName("fallback") Instance<ChatModel> fallback,
            @ModelName("primary") Instance<StreamingChatModel> streamingPrimary,
            @ModelName("secondary") Instance<StreamingChatModel> streamingSecondary,
            @ModelName("fallback") Instance<StreamingChatModel> streamingFallback) {
        this.primary = primary;
        this.secondary = secondary;
        this.fallback = fallback;
        this.streamingPrimary = streamingPrimary;
        this.streamingSecondary = streamingSecondary;
        this.streamingFallback = streamingFallback;
    }

    @Override
    public String kind() {
        return "openai";
    }

    @Override
    public ChatModel chat(String tier) {
        return switch (tier) {
            case ServedTier.PRIMARY -> primary.get();
            case ServedTier.SECONDARY -> secondary.get();
            case ServedTier.FALLBACK -> fallback.get();
            default -> throw new IllegalArgumentException("Unknown model tier: " + tier);
        };
    }

    @Override
    public StreamingChatModel streaming(String tier) {
        return switch (tier) {
            case ServedTier.PRIMARY -> streamingPrimary.get();
            case ServedTier.SECONDARY -> streamingSecondary.get();
            case ServedTier.FALLBACK -> streamingFallback.get();
            default -> throw new IllegalArgumentException("Unknown model tier: " + tier);
        };
    }
}

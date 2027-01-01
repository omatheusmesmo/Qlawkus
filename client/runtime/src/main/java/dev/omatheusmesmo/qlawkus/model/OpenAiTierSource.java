package dev.omatheusmesmo.qlawkus.model;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import io.quarkiverse.langchain4j.ModelName;

/**
 * The OpenAI compatible client, which every current {@link ProviderKind} uses, plus the Ollama fallback those kinds
 * share.
 */
@ApplicationScoped
public class OpenAiTierSource implements TierSource {

    private final ChatModel primary;
    private final ChatModel secondary;
    private final ChatModel fallback;
    private final StreamingChatModel streamingPrimary;
    private final StreamingChatModel streamingSecondary;
    private final StreamingChatModel streamingFallback;

    @Inject
    public OpenAiTierSource(@ModelName("primary") ChatModel primary, @ModelName("secondary") ChatModel secondary,
            @ModelName("fallback") ChatModel fallback, @ModelName("primary") StreamingChatModel streamingPrimary,
            @ModelName("secondary") StreamingChatModel streamingSecondary,
            @ModelName("fallback") StreamingChatModel streamingFallback) {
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
            case ServedTier.PRIMARY -> primary;
            case ServedTier.SECONDARY -> secondary;
            case ServedTier.FALLBACK -> fallback;
            default -> throw new IllegalArgumentException("Unknown model tier: " + tier);
        };
    }

    @Override
    public StreamingChatModel streaming(String tier) {
        return switch (tier) {
            case ServedTier.PRIMARY -> streamingPrimary;
            case ServedTier.SECONDARY -> streamingSecondary;
            case ServedTier.FALLBACK -> streamingFallback;
            default -> throw new IllegalArgumentException("Unknown model tier: " + tier);
        };
    }
}

package dev.omatheusmesmo.qlawkus.redaction;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.omatheusmesmo.qlawkus.model.ModelTier;
import io.quarkiverse.langchain4j.ModelName;

/** The tiers of the chat model as the rest of the agent uses them. With redaction off they are the bare provider beans. */
@ApplicationScoped
public class ModelTiers {

    private final Redaction redaction;

    @Inject
    public ModelTiers(Redaction redaction) {
        this.redaction = redaction;
    }

    @Produces
    @Singleton
    @ModelTier("primary")
    ChatModel primary(@ModelName("primary") ChatModel tier) {
        return redacting(tier);
    }

    @Produces
    @Singleton
    @ModelTier("secondary")
    ChatModel secondary(@ModelName("secondary") ChatModel tier) {
        return redacting(tier);
    }

    @Produces
    @Singleton
    @ModelTier("fallback")
    ChatModel fallback(@ModelName("fallback") ChatModel tier) {
        return redacting(tier);
    }

    @Produces
    @Singleton
    @ModelTier("primary")
    StreamingChatModel streamingPrimary(@ModelName("primary") StreamingChatModel tier) {
        return redacting(tier);
    }

    @Produces
    @Singleton
    @ModelTier("secondary")
    StreamingChatModel streamingSecondary(@ModelName("secondary") StreamingChatModel tier) {
        return redacting(tier);
    }

    @Produces
    @Singleton
    @ModelTier("fallback")
    StreamingChatModel streamingFallback(@ModelName("fallback") StreamingChatModel tier) {
        return redacting(tier);
    }

    private ChatModel redacting(ChatModel tier) {
        return redaction.enabled() ? new RedactingChatModel(tier, redaction) : tier;
    }

    private StreamingChatModel redacting(StreamingChatModel tier) {
        return redaction.enabled() ? new RedactingStreamingChatModel(tier, redaction) : tier;
    }
}

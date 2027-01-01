package dev.omatheusmesmo.qlawkus.redaction;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.omatheusmesmo.qlawkus.model.ModelTier;
import dev.omatheusmesmo.qlawkus.usage.SpendGate;
import dev.omatheusmesmo.qlawkus.usage.UsageRecorder;
import io.quarkiverse.langchain4j.ModelName;

/**
 * The tiers of the chat model as the rest of the agent uses them: every answer is counted, the spending
 * limit is checked before each call, and with redaction on the
 * provider gets placeholders. The build refuses a bean that goes around them, so no call is missed.
 */
@ApplicationScoped
public class ModelTiers {

    private final Redaction redaction;
    private final UsageRecorder usage;
    private final SpendGate spending;

    @Inject
    public ModelTiers(Redaction redaction, UsageRecorder usage, SpendGate spending) {
        this.redaction = redaction;
        this.usage = usage;
        this.spending = spending;
    }

    @Produces
    @Singleton
    @ModelTier("primary")
    ChatModel primary(@ModelName("primary") ChatModel tier) {
        return new TierChatModel("primary", tier, redaction, usage, spending);
    }

    @Produces
    @Singleton
    @ModelTier("secondary")
    ChatModel secondary(@ModelName("secondary") ChatModel tier) {
        return new TierChatModel("secondary", tier, redaction, usage, spending);
    }

    @Produces
    @Singleton
    @ModelTier("fallback")
    ChatModel fallback(@ModelName("fallback") ChatModel tier) {
        return new TierChatModel("fallback", tier, redaction, usage, spending);
    }

    @Produces
    @Singleton
    @ModelTier("primary")
    StreamingChatModel streamingPrimary(@ModelName("primary") StreamingChatModel tier) {
        return new TierStreamingChatModel("primary", tier, redaction, usage, spending);
    }

    @Produces
    @Singleton
    @ModelTier("secondary")
    StreamingChatModel streamingSecondary(@ModelName("secondary") StreamingChatModel tier) {
        return new TierStreamingChatModel("secondary", tier, redaction, usage, spending);
    }

    @Produces
    @Singleton
    @ModelTier("fallback")
    StreamingChatModel streamingFallback(@ModelName("fallback") StreamingChatModel tier) {
        return new TierStreamingChatModel("fallback", tier, redaction, usage, spending);
    }
}

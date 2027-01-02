package dev.omatheusmesmo.qlawkus.redaction;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.omatheusmesmo.qlawkus.model.ActiveModel;
import dev.omatheusmesmo.qlawkus.model.ModelTier;
import dev.omatheusmesmo.qlawkus.model.TierSource;
import dev.omatheusmesmo.qlawkus.usage.SpendGate;
import dev.omatheusmesmo.qlawkus.usage.UsageRecorder;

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
    private final TierSource source;

    @Inject
    public ModelTiers(Redaction redaction, UsageRecorder usage, SpendGate spending, Instance<TierSource> sources,
            ActiveModel active) {
        this(redaction, usage, spending, pick(sources, active.nativePrefix()));
    }

    public ModelTiers(Redaction redaction, UsageRecorder usage, SpendGate spending, TierSource source) {
        this.redaction = redaction;
        this.usage = usage;
        this.spending = spending;
        this.source = source;
    }

    static TierSource pick(Iterable<TierSource> sources, String prefix) {
        TierSource found = null;
        for (TierSource source : sources) {
            if (prefix.equalsIgnoreCase(source.kind())) {
                if (found != null) {
                    throw new IllegalStateException("More than one chat client for " + prefix + ".");
                }
                found = source;
            }
        }
        if (found == null) {
            String message = "anthropic".equalsIgnoreCase(prefix)
                    ? "No chat client for anthropic. Add the model.anthropic capability to use LLM_KIND=anthropic."
                    : "No chat client for " + prefix + ".";
            throw new IllegalStateException(message);
        }
        return found;
    }

    @Produces
    @Singleton
    @ModelTier("primary")
    ChatModel primary() {
        return wrap("primary", source.chat("primary"));
    }

    @Produces
    @Singleton
    @ModelTier("secondary")
    ChatModel secondary() {
        return wrap("secondary", source.chat("secondary"));
    }

    @Produces
    @Singleton
    @ModelTier("fallback")
    ChatModel fallback() {
        return wrap("fallback", source.chat("fallback"));
    }

    @Produces
    @Singleton
    @ModelTier("primary")
    StreamingChatModel streamingPrimary() {
        return wrapStreaming("primary", source.streaming("primary"));
    }

    @Produces
    @Singleton
    @ModelTier("secondary")
    StreamingChatModel streamingSecondary() {
        return wrapStreaming("secondary", source.streaming("secondary"));
    }

    @Produces
    @Singleton
    @ModelTier("fallback")
    StreamingChatModel streamingFallback() {
        return wrapStreaming("fallback", source.streaming("fallback"));
    }

    private ChatModel wrap(String name, ChatModel tier) {
        return new TierChatModel(name, tier, redaction, usage, spending);
    }

    private StreamingChatModel wrapStreaming(String name, StreamingChatModel tier) {
        return new TierStreamingChatModel(name, tier, redaction, usage, spending);
    }
}

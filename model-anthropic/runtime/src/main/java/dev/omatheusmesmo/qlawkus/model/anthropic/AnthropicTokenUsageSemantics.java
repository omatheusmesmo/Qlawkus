package dev.omatheusmesmo.qlawkus.model.anthropic;

import jakarta.enterprise.context.ApplicationScoped;

import dev.langchain4j.model.anthropic.AnthropicTokenUsage;
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.model.TokenUsageSemantics;

/**
 * Anthropic usage conventions: cache reads and cache writes sit beside {@code inputTokenCount()},
 * while thinking tokens sit inside {@code outputTokenCount()}.
 */
@ApplicationScoped
public class AnthropicTokenUsageSemantics implements TokenUsageSemantics {

    @Override
    public boolean supports(TokenUsage usage) {
        return usage instanceof AnthropicTokenUsage;
    }

    @Override
    public boolean cacheBesideInput() {
        return true;
    }
}

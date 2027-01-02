package dev.omatheusmesmo.qlawkus.model;

import jakarta.enterprise.context.ApplicationScoped;

import dev.langchain4j.model.openai.OpenAiTokenUsage;
import dev.langchain4j.model.output.TokenUsage;

/**
 * OpenAI-compatible usage conventions: cached reads and cache writes sit inside {@code inputTokenCount()}, and
 * reasoning tokens sit inside {@code outputTokenCount()}.
 */
@ApplicationScoped
public class OpenAiTokenUsageSemantics implements TokenUsageSemantics {

    @Override
    public boolean supports(TokenUsage usage) {
        return usage instanceof OpenAiTokenUsage;
    }

    @Override
    public Integer cacheWriteTokens(TokenUsage usage) {
        if (usage instanceof OpenAiTokenUsage openAi && openAi.inputTokensDetails() != null) {
            return openAi.inputTokensDetails().cacheWriteTokens();
        }
        return null;
    }

    @Override
    public Integer thinkingTokens(TokenUsage usage) {
        if (usage instanceof OpenAiTokenUsage openAi && openAi.outputTokensDetails() != null) {
            return openAi.outputTokensDetails().reasoningTokens();
        }
        return null;
    }
}

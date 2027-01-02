package dev.omatheusmesmo.qlawkus.model.anthropic;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;

import dev.langchain4j.model.anthropic.AnthropicChatModel;
import dev.langchain4j.model.anthropic.AnthropicStreamingChatModel;
import io.quarkiverse.langchain4j.ModelBuilderCustomizer;

/**
 * Clears settings that {@code quarkus-langchain4j-anthropic} cannot omit through config alone:
 * {@code max-retries} must be at least 1 in config (so we set 0 here and let Qlawkus guards own retries),
 * and the default {@code temperature} and {@code top-p} are rejected by newer Claude models such as 5.5/5.6.
 */
@ApplicationScoped
public class AnthropicModelCustomizers {

    @Produces
    @ApplicationScoped
    ModelBuilderCustomizer<AnthropicChatModel.AnthropicChatModelBuilder> chatModel() {
        return builder -> builder
                .maxRetries(0)
                .temperature(null)
                .topP(null)
                .topK(null);
    }

    @Produces
    @ApplicationScoped
    ModelBuilderCustomizer<AnthropicStreamingChatModel.AnthropicStreamingChatModelBuilder> streamingChatModel() {
        return builder -> builder
                .temperature(null)
                .topP(null)
                .topK(null);
    }
}

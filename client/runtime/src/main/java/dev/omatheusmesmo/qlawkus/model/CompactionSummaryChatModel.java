package dev.omatheusmesmo.qlawkus.model;

import java.util.OptionalInt;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkiverse.langchain4j.ModelName;

/**
 * Dedicated {@code ChatModel} used by context-compaction summarization ({@code summary.model-name}).
 * Routes to the same-provider {@code secondary} tier when enabled (else the Ollama {@code fallback}
 * tier) under {@link WorkloadContext#BATCH} so compaction never consumes primary interactive quota,
 * and scrubs every generated summary through {@link SecretRedactor} before returning it.
 */
@ApplicationScoped
@ModelName(CompactionSummaryChatModel.MODEL_NAME)
public class CompactionSummaryChatModel implements ChatModel {

    public static final String MODEL_NAME = "compaction-summary";

    private final ChatModel secondary;
    private final ChatModel fallback;
    private final PrimaryChatGuard guard;
    private final ModelFallbackConfig config;
    private final SecretRedactor redactor;
    private final OptionalInt secondaryWindow;
    private final OptionalInt fallbackWindow;

    @Inject
    public CompactionSummaryChatModel(
            @ModelName("secondary") ChatModel secondary,
            @ModelName("fallback") ChatModel fallback,
            PrimaryChatGuard guard,
            ModelFallbackConfig config,
            SecretRedactor redactor) {
        this.secondary = secondary;
        this.fallback = fallback;
        this.guard = guard;
        this.config = config;
        this.redactor = redactor;
        ModelFallbackConfig.ContextWindow windows = config.contextWindow();
        this.secondaryWindow = windows == null ? OptionalInt.empty() : windows.secondary();
        this.fallbackWindow = windows != null && windows.fallback().isPresent()
                ? windows.fallback()
                : FallbackChatModel.ollamaNumCtx();
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        ChatResponse response = WorkloadContext.callAs(WorkloadContext.BATCH, () -> summarize(request));
        return redact(response);
    }

    private ChatResponse summarize(ChatRequest request) {
        if (config.secondaryEnabled()) {
            if (config.fallbackEnabled()) {
                return guard.call(
                        () -> callSecondary(request),
                        AgentMeters.TIER_FALLBACK,
                        () -> callFallback(request));
            }
            return guard.callWithoutFallback(() -> callSecondary(request));
        }
        if (!config.fallbackEnabled()) {
            throw new IllegalStateException("No compaction summary model tier is enabled.");
        }
        return guard.callWithoutFallback(() -> callFallback(request));
    }

    private ChatResponse callSecondary(ChatRequest request) {
        ModelScope.admit();
        return secondary.chat(FallbackChatModel.fitted(
                FallbackRequests.forFallback(request), ServedTier.SECONDARY, secondaryWindow));
    }

    private ChatResponse callFallback(ChatRequest request) {
        ModelScope.admit();
        return fallback.chat(FallbackChatModel.fitted(
                FallbackChatModel.sanitizeForOllama(request), ServedTier.FALLBACK, fallbackWindow));
    }

    private ChatResponse redact(ChatResponse response) {
        if (response == null || response.aiMessage() == null || response.aiMessage().text() == null) {
            return response;
        }
        String redacted = redactor.redact(response.aiMessage().text());
        return response.toBuilder()
                .aiMessage(response.aiMessage().withText(redacted))
                .build();
    }

    @Override
    public ChatRequestParameters defaultRequestParameters() {
        return config.secondaryEnabled()
                ? secondary.defaultRequestParameters()
                : fallback.defaultRequestParameters();
    }

    @Override
    public Set<Capability> supportedCapabilities() {
        return config.secondaryEnabled()
                ? secondary.supportedCapabilities()
                : fallback.supportedCapabilities();
    }
}

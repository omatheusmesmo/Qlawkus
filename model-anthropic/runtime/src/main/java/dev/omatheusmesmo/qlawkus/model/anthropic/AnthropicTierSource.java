package dev.omatheusmesmo.qlawkus.model.anthropic;

import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.request.DefaultChatRequestParameters;
import dev.langchain4j.model.chat.request.ToolChoice;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.CompleteToolCall;
import dev.langchain4j.model.chat.response.PartialResponse;
import dev.langchain4j.model.chat.response.PartialResponseContext;
import dev.langchain4j.model.chat.response.PartialThinking;
import dev.langchain4j.model.chat.response.PartialThinkingContext;
import dev.langchain4j.model.chat.response.PartialToolCall;
import dev.langchain4j.model.chat.response.PartialToolCallContext;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.omatheusmesmo.qlawkus.model.OpenAiTierSource;
import dev.omatheusmesmo.qlawkus.model.ServedTier;
import dev.omatheusmesmo.qlawkus.model.TierSource;
import io.quarkiverse.langchain4j.ModelName;

/**
 * The Anthropic client behind the {@code anthropic} prefix. Reuses the Ollama fallback owned by
 * {@link OpenAiTierSource} without duplicating its injection points, resolves models lazily so
 * {@link #kind()} never builds one, strips sampling parameters and forced tool choice that newer
 * Claude models reject, and maps mid-stream {@code AnthropicStreamingException} errors onto HTTP
 * status-backed exceptions.
 */
@ApplicationScoped
public class AnthropicTierSource implements TierSource {

    public static final String PRIMARY_MODEL = "anthropic-primary";
    public static final String SECONDARY_MODEL = "anthropic-secondary";

    private final Instance<ChatModel> primary;
    private final Instance<ChatModel> secondary;
    private final Instance<StreamingChatModel> streamingPrimary;
    private final Instance<StreamingChatModel> streamingSecondary;
    private final OpenAiTierSource fallbackSource;

    @Inject
    public AnthropicTierSource(@ModelName(PRIMARY_MODEL) Instance<ChatModel> primary,
            @ModelName(SECONDARY_MODEL) Instance<ChatModel> secondary,
            @ModelName(PRIMARY_MODEL) Instance<StreamingChatModel> streamingPrimary,
            @ModelName(SECONDARY_MODEL) Instance<StreamingChatModel> streamingSecondary,
            OpenAiTierSource fallbackSource) {
        this.primary = primary;
        this.secondary = secondary;
        this.streamingPrimary = streamingPrimary;
        this.streamingSecondary = streamingSecondary;
        this.fallbackSource = fallbackSource;
    }

    @Override
    public String kind() {
        return "anthropic";
    }

    @Override
    public ChatModel chat(String tier) {
        return switch (tier) {
            case ServedTier.PRIMARY -> new SanitizedChatModel(primary.get());
            case ServedTier.SECONDARY -> new SanitizedChatModel(secondary.get());
            case ServedTier.FALLBACK -> fallbackSource.chat(ServedTier.FALLBACK);
            default -> throw new IllegalArgumentException("Unknown model tier: " + tier);
        };
    }

    @Override
    public StreamingChatModel streaming(String tier) {
        return switch (tier) {
            case ServedTier.PRIMARY -> new SanitizedStreamingChatModel(streamingPrimary.get());
            case ServedTier.SECONDARY -> new SanitizedStreamingChatModel(streamingSecondary.get());
            case ServedTier.FALLBACK -> fallbackSource.streaming(ServedTier.FALLBACK);
            default -> throw new IllegalArgumentException("Unknown model tier: " + tier);
        };
    }

    static ChatRequest sanitize(ChatRequest request) {
        if (request == null) {
            return null;
        }
        ChatRequestParameters parameters = request.parameters();
        if (parameters == null) {
            return request;
        }
        boolean hasSampling = parameters.temperature() != null || parameters.topP() != null
                || parameters.topK() != null;
        boolean forcedTools = parameters.toolChoice() == ToolChoice.REQUIRED;
        if (!hasSampling && !forcedTools) {
            return request;
        }
        DefaultChatRequestParameters.Builder<?> cleaned = DefaultChatRequestParameters.builder()
                .overrideWith(parameters)
                .temperature(null)
                .topP(null)
                .topK(null);
        if (forcedTools) {
            cleaned.toolChoice(null);
        }
        return ChatRequest.builder()
                .messages(request.messages())
                .parameters(cleaned.build())
                .build();
    }

    private record SanitizedChatModel(ChatModel delegate) implements ChatModel {

        @Override
        public ChatResponse doChat(ChatRequest request) {
            return delegate.chat(sanitize(request));
        }

        @Override
        public ChatRequestParameters defaultRequestParameters() {
            return delegate.defaultRequestParameters();
        }

        @Override
        public Set<Capability> supportedCapabilities() {
            return delegate.supportedCapabilities();
        }
    }

    private record SanitizedStreamingChatModel(StreamingChatModel delegate) implements StreamingChatModel {

        @Override
        public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
            delegate.chat(sanitize(request), new StreamingChatResponseHandler() {
                @Override
                public void onPartialResponse(String partialResponse) {
                    handler.onPartialResponse(partialResponse);
                }

                @Override
                public void onPartialResponse(PartialResponse partialResponse, PartialResponseContext context) {
                    handler.onPartialResponse(partialResponse, context);
                }

                @Override
                public void onPartialThinking(PartialThinking partialThinking) {
                    handler.onPartialThinking(partialThinking);
                }

                @Override
                public void onPartialThinking(PartialThinking partialThinking, PartialThinkingContext context) {
                    handler.onPartialThinking(partialThinking, context);
                }

                @Override
                public void onPartialToolCall(PartialToolCall partialToolCall) {
                    handler.onPartialToolCall(partialToolCall);
                }

                @Override
                public void onPartialToolCall(PartialToolCall partialToolCall, PartialToolCallContext context) {
                    handler.onPartialToolCall(partialToolCall, context);
                }

                @Override
                public void onCompleteToolCall(CompleteToolCall completeToolCall) {
                    handler.onCompleteToolCall(completeToolCall);
                }

                @Override
                public void onCompleteResponse(ChatResponse completeResponse) {
                    handler.onCompleteResponse(completeResponse);
                }

                @Override
                public void onError(Throwable error) {
                    handler.onError(AnthropicStreamErrors.classify(error));
                }
            });
        }

        @Override
        public ChatRequestParameters defaultRequestParameters() {
            return delegate.defaultRequestParameters();
        }

        @Override
        public Set<Capability> supportedCapabilities() {
            return delegate.supportedCapabilities();
        }
    }
}

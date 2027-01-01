package dev.omatheusmesmo.qlawkus.model;

import java.util.Optional;

import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.request.DefaultChatRequestParameters;

/**
 * The model tier one turn asked for, carried as the model name of its request parameters. The AI service puts the
 * parameters it was given on every model call of the turn, so the choice follows a streamed tool round to whatever
 * thread continues it, and no other turn or call can see it. The fallback models take it off before a provider does.
 */
public final class TierPin {

    private static final String PREFIX = "qlawkus-tier:";

    private TierPin() {
    }

    /** Parameters that keep every model call of a turn on {@code tier}. */
    public static ChatRequestParameters to(String tier) {
        return ChatRequestParameters.builder().modelName(PREFIX + tier).build();
    }

    static Optional<String> of(ChatRequest request) {
        return Optional.ofNullable(request.modelName()).filter(name -> name.startsWith(PREFIX))
                .map(name -> name.substring(PREFIX.length()));
    }

    /** The request as it is without the pin, so the primary gets its own model name from {@code defaults}. */
    static ChatRequest removed(ChatRequest request, ChatRequestParameters defaults) {
        String name = defaults == null ? null : defaults.modelName();
        ChatRequestParameters parameters = name == null
                ? DefaultChatRequestParameters.builder().overrideWith(request.parameters()).modelName(null).build()
                : request.parameters().overrideWith(ChatRequestParameters.builder().modelName(name).build());
        return ChatRequest.builder().messages(request.messages()).parameters(parameters).build();
    }
}

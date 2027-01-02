package dev.omatheusmesmo.qlawkus.model.anthropic;

import java.util.Map;

import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.model.anthropic.internal.api.AnthropicStreamingException;
import dev.omatheusmesmo.qlawkus.logging.FailureChain;
import io.quarkiverse.langchain4j.QuarkusHttpException;

/**
 * Maps an {@link AnthropicStreamingException} (which carries Anthropic's error {@code type} and no HTTP status)
 * onto the HTTP-backed LangChain4j exceptions that {@code ModelProblems}, {@code PrimaryChatGuard} and
 * {@code PermanentFailures} already classify.
 */
final class AnthropicStreamErrors {

    private AnthropicStreamErrors() {
    }

    static Throwable classify(Throwable error) {
        return FailureChain.first(error, AnthropicStreamingException.class)
                .map(AnthropicStreamErrors::map)
                .orElse(error);
    }

    private static Throwable map(AnthropicStreamingException failure) {
        String type = failure.type();
        if (type == null || type.isBlank()) {
            return failure;
        }
        String body = "{\"error\":{\"type\":\"" + type + "\"}}";
        return switch (type) {
            case "authentication_error" -> new AuthenticationException(http(401, body));
            case "permission_error" -> new AuthenticationException(http(403, body));
            case "not_found_error" -> new ModelNotFoundException(http(404, body));
            case "invalid_request_error" -> new InvalidRequestException(http(400, body));
            case "rate_limit_error" -> new RateLimitException(http(429, body));
            case "overloaded_error" -> new InternalServerException(http(529, body));
            case "api_error" -> new InternalServerException(http(500, body));
            default -> failure;
        };
    }

    private static QuarkusHttpException http(int status, String body) {
        return new QuarkusHttpException(status, body, Map.of());
    }
}

package dev.omatheusmesmo.qlawkus.model;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.function.Supplier;

import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;
import org.eclipse.microprofile.faulttolerance.exceptions.TimeoutException;

import dev.langchain4j.model.chat.response.ChatResponse;
import dev.omatheusmesmo.qlawkus.logging.FailureChain;
import io.smallrye.faulttolerance.api.TypedGuard;

/**
 * Stops the provider client from repeating a call that timed out. The langchain4j model repeats a failed
 * call once by itself, after a sleep of at least 500 ms, and the property that sets it ({@code
 * quarkus.langchain4j.openai.*.max-retries}) cannot go below 1, so the retry cannot be switched off. That
 * retry checks the interrupt flag of the thread, and only there. This deadline fires {@link #MARGIN} after
 * the client timeout, which is inside that sleep: the interrupt ends the sleep, the retry is abandoned, and
 * one timeout costs one request instead of two. If the client timeout fires late the interrupt lands in the
 * first wait instead and the provider retries as before, so the failure is a longer wait, never a wrong
 * answer; {@code PrimaryTimeoutFallbackTest} pins the request count.
 *
 * <p>
 * Only the blocking call needs it. The streaming model has no such retry, and a deadline around a
 * stream would cut a long generation that is healthy.
 */
public final class ClientDeadline {

    /** Where the deadline sits after the client timeout: inside the retry's sleep, which is 500 ms or more. */
    static final Duration MARGIN = Duration.ofMillis(400);

    private static final String OPENAI_TIMEOUT = "quarkus.langchain4j.openai.\"%s\".timeout";
    private static final String OPENAI_DEFAULT_TIMEOUT = "quarkus.langchain4j.openai.timeout";
    private static final String DEFAULT_TIMEOUT = "quarkus.langchain4j.timeout";
    private static final Duration EXTENSION_TIMEOUT = Duration.ofSeconds(10);
    private static final String PROVIDER = "quarkus.langchain4j.\"%s\".chat-model.provider";
    private static final String OPENAI = "openai";

    private final TypedGuard<ChatResponse> guard;
    private final Duration timeout;

    private ClientDeadline(TypedGuard<ChatResponse> guard, Duration timeout) {
        this.guard = guard;
        this.timeout = timeout;
    }

    /**
     * The deadline for the named chat model, or a pass-through when that model is not an OpenAI compatible
     * client (the only one whose retry this works around). The timeout is the one the client uses: the
     * model's own, else the extension's shared one, else its default of 10 seconds.
     */
    public static ClientDeadline forModel(String modelName) {
        Config config = ConfigProvider.getConfig();
        boolean openAi = config.getOptionalValue(PROVIDER.formatted(modelName), String.class)
                .map(OPENAI::equalsIgnoreCase)
                .orElse(true);
        if (!openAi) {
            return new ClientDeadline(null, null);
        }
        Duration timeout = config.getOptionalValue(OPENAI_TIMEOUT.formatted(modelName), Duration.class)
                .or(() -> config.getOptionalValue(OPENAI_DEFAULT_TIMEOUT, Duration.class))
                .or(() -> config.getOptionalValue(DEFAULT_TIMEOUT, Duration.class))
                .orElse(EXTENSION_TIMEOUT);
        long millis = timeout.plus(MARGIN).toMillis();
        return new ClientDeadline(TypedGuard.create(ChatResponse.class)
                .withTimeout().duration(millis, ChronoUnit.MILLIS).done()
                .build(), timeout);
    }

    public boolean active() {
        return guard != null;
    }

    ChatResponse run(Supplier<ChatResponse> call) {
        if (!active()) {
            return call.get();
        }
        long started = System.nanoTime();
        try {
            return guard.get(call::get);
        } catch (TimeoutException late) {
            throw new ModelTimeoutException(late);
        } catch (RuntimeException failure) {
            if (isInterrupted(failure) && System.nanoTime() - started < timeout.toNanos()) {
                throw new AbandonedCallException(failure);
            }
            throw failure;
        }
    }

    /** An interrupt from the client's own timeout looks the same, but never comes before that timeout. */
    private static boolean isInterrupted(Throwable failure) {
        return FailureChain.first(failure, InterruptedException.class).isPresent();
    }
}

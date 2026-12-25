package dev.omatheusmesmo.qlawkus.decision;

import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.faulttolerance.Bulkhead;
import org.eclipse.microprofile.faulttolerance.CircuitBreaker;
import org.eclipse.microprofile.faulttolerance.Timeout;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.cognition.ConversationFormatter;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnGate;
import dev.omatheusmesmo.qlawkus.cognition.gate.TurnQuestion;

/** Asks the active decision model whether a turn is worth a generation; with none active every turn is. */
@ApplicationScoped
public class DecisionTurnGate implements TurnGate {

    private static final int MAX_INPUT_CHARS = 12_000;

    private final DecisionProviders providers;
    private final DecisionCall call;

    @Inject
    DecisionTurnGate(DecisionProviders providers, DecisionCall call) {
        this.providers = providers;
        this.call = call;
    }

    @Override
    @Timeout(5000)
    @Bulkhead(2)
    @CircuitBreaker(requestVolumeThreshold = 4, failureRatio = 0.5, delay = 60000)
    public boolean worthIt(TurnQuestion question, List<ChatMessage> messages) {
        Optional<DecisionProvider> provider = providers.active();
        if (provider.isEmpty()) {
            return true;
        }
        var exchange = ConversationFormatter.format(messages.stream()
                .filter(message -> message instanceof UserMessage || message instanceof AiMessage)
                .toList());
        if (exchange.isBlank() || exchange.length() > MAX_INPUT_CHARS) {
            return true;
        }
        return call.yes(provider.get(), question.id(), question.text(), exchange);
    }
}

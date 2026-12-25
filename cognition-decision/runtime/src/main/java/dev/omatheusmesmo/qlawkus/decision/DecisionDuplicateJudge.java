package dev.omatheusmesmo.qlawkus.decision;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.faulttolerance.Bulkhead;
import org.eclipse.microprofile.faulttolerance.CircuitBreaker;
import org.eclipse.microprofile.faulttolerance.Timeout;

import dev.omatheusmesmo.qlawkus.cognition.review.DuplicateJudge;

/**
 * Tells the nightly memory review whether two close facts are one fact said twice. The question is
 * yes only for a plain rewording: a correction, a negation, a change of date, name or number answers
 * no, and so does anything the model is unsure of, since the threshold is high and a fact deleted in
 * error is gone. With no decision model active it answers yes, which is the review's behavior without a
 * judge. It has its own guard, so its breaker never shares state with the turn gate or the chat models.
 */
@ApplicationScoped
public class DecisionDuplicateJudge implements DuplicateJudge {

    static final String QUESTION_ID = "duplicate-fact";
    private static final String QUESTION = "Do Statement A and Statement B state exactly the same fact, only worded "
            + "differently? Answer No if one negates, corrects, updates or narrows the other, or if they differ in "
            + "any detail such as a date, a name, a number or a preference that has changed.";

    private final DecisionProviders providers;
    private final DecisionCall call;

    @Inject
    DecisionDuplicateJudge(DecisionProviders providers, DecisionCall call) {
        this.providers = providers;
        this.call = call;
    }

    @Override
    @Timeout(5000)
    @Bulkhead(2)
    @CircuitBreaker(requestVolumeThreshold = 4, failureRatio = 0.5, delay = 60000)
    public boolean sameFact(String kept, String candidate) {
        return providers.active()
                .map(provider -> call.yes(provider, QUESTION_ID, QUESTION,
                        "Statement A: " + kept + "\nStatement B: " + candidate))
                .orElse(true);
    }
}

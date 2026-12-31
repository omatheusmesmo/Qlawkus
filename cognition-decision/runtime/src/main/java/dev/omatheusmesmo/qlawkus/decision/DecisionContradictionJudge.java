package dev.omatheusmesmo.qlawkus.decision;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.faulttolerance.Bulkhead;
import org.eclipse.microprofile.faulttolerance.CircuitBreaker;
import org.eclipse.microprofile.faulttolerance.Timeout;

import dev.langchain4j.model.decision.request.YesNoQuestion;
import dev.omatheusmesmo.qlawkus.cognition.review.ContradictionJudge;

/**
 * Tells the nightly memory review whether two close facts contradict each other. It is a question of its own, and not an
 * option of the one about duplicates, so that one keeps the threshold a deletion rests on. With no decision model active it
 * answers no. It has its own guard, so a failure here never stops the search for duplicates.
 */
@ApplicationScoped
public class DecisionContradictionJudge implements ContradictionJudge {

    static final String QUESTION_ID = "contradicting-fact";
    private static final YesNoQuestion QUESTION = YesNoQuestion.builder()
            .text("Do Statement A and Statement B contradict each other?")
            .yesWhen("One of them denies or replaces what the other says, or gives another value for the same thing, so both "
                    + "cannot be true today")
            .noWhen("Both can be true today, because they are about different things or one only adds detail")
            .build();

    private final DecisionProviders providers;
    private final DecisionCall call;

    @Inject
    DecisionContradictionJudge(DecisionProviders providers, DecisionCall call) {
        this.providers = providers;
        this.call = call;
    }

    @Override
    @Timeout(5000)
    @Bulkhead(2)
    @CircuitBreaker(requestVolumeThreshold = 4, failureRatio = 0.5, delay = 60000)
    public boolean contradicts(String fact, String other) {
        return providers.active()
                .map(provider -> call.yes(provider, QUESTION_ID, QUESTION,
                        "Statement A: " + fact + "\nStatement B: " + other))
                .orElse(false);
    }
}

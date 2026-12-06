package dev.omatheusmesmo.qlawkus.crew;

import java.util.Optional;

/**
 * Optional SPI implemented by {@code qlawkus-specialists} so messaging commands, button presses, and reply-to
 * messages route directly to waiting worker questions and running crews without calling the coordinator model.
 */
public interface CrewInteraction {

    /** Result of handling a question answer or owner note command. */
    record Outcome(boolean accepted, boolean refused, String message) {
    }

    /** Records the platform message identifier for a delivered worker question card. */
    void recordQuestionMessageRef(String questionId, String providerId, String chatId, String messageRef);

    /** Answers a waiting worker question by its identifier using compare-and-set. */
    Outcome answerQuestion(String questionId, String answer, String actor);

    /** Answers a waiting worker question by selecting option {@code optionIndex} using compare-and-set. */
    Outcome answerQuestionOption(String questionId, int optionIndex, String actor);

    /**
     * Answers a worker question identified by the provider message being replied to, or returns empty when the
     * referenced message is not a worker question.
     */
    Optional<Outcome> answerQuestionByMessageRef(String providerId, String chatId, String messageRef, String answer,
            String actor);

    /** Sends an owner note to a crew or to one worker in it from {@code /note <crew> [worker] <text>}. */
    Outcome sendNote(String crewId, String bodyAfterCrewId, String actor);
}

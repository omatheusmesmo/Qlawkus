package dev.omatheusmesmo.qlawkus.specialists;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.crew.CrewInteraction;

/** Bridges the core {@link CrewInteraction} SPI to {@link CrewService}. */
@ApplicationScoped
public class SpecialistsCrewInteraction implements CrewInteraction {

    private final CrewService crews;

    @Inject
    public SpecialistsCrewInteraction(CrewService crews) {
        this.crews = crews;
    }

    @Override
    public void recordQuestionMessageRef(String questionId, String providerId, String chatId, String messageRef) {
        crews.recordQuestionMessageRef(questionId, providerId, chatId, messageRef);
    }

    @Override
    public Outcome answerQuestion(String questionId, String answer, String actor) {
        return crews.answerQuestion(questionId, answer, actor);
    }

    @Override
    public Outcome answerQuestionOption(String questionId, int optionIndex, String actor) {
        return crews.answerQuestionOption(questionId, optionIndex, actor);
    }

    @Override
    public Optional<Outcome> answerQuestionByMessageRef(String providerId, String chatId, String messageRef,
            String answer, String actor) {
        return crews.answerQuestionByMessageRef(providerId, chatId, messageRef, answer, actor);
    }

    @Override
    public Optional<Outcome> answerOnlyPendingQuestion(String crewId, String answer, String actor) {
        return crews.answerOnlyPendingQuestion(crewId, answer, actor);
    }

    @Override
    public Outcome sendNote(String crewId, String bodyAfterCrewId, String actor) {
        return crews.addNoteCommand(crewId, bodyAfterCrewId, actor);
    }

    @Override
    public Outcome retryWorker(String crewId, String workerName, String note, String actor) {
        return crews.retryWorkerCommand(crewId, workerName, note, actor);
    }
}

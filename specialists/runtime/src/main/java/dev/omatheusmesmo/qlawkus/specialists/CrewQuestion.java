package dev.omatheusmesmo.qlawkus.specialists;

import java.time.Instant;
import java.util.List;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * One question raised by a crew worker and stored on the crew board. Never written to long-term facts or
 * journals.
 */
@RegisterForReflection
public record CrewQuestion(String id, String question, List<String> options, QuestionState state,
        Instant askedAt, Instant answeredAt, String answer, String actor, String providerId, String chatId,
        String messageId) {

    public CrewQuestion {
        options = options == null ? List.of() : List.copyOf(options);
    }

    CrewQuestion withMessageRef(String provider, String chat, String message) {
        return new CrewQuestion(id, question, options, state, askedAt, answeredAt, answer, actor, provider, chat,
                message);
    }

    CrewQuestion settled(QuestionState outcome, Instant at, String answerText, String decidedBy) {
        return new CrewQuestion(id, question, options, outcome, askedAt, at, answerText, decidedBy, providerId,
                chatId, messageId);
    }
}

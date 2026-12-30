package dev.omatheusmesmo.qlawkus.feedback;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.cognition.RecalledFacts;
import dev.omatheusmesmo.qlawkus.session.OwnerSessions;
import dev.omatheusmesmo.qlawkus.session.SessionTranscript;
import dev.omatheusmesmo.qlawkus.skill.SkillUses;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

/**
 * Marks a reply as helpful or not. The first mark needs the turn in the conversation, because it copies which facts and
 * skills the reply had. After that the mark can be changed or removed also when a compaction dropped the turn or the
 * session was closed.
 */
@ApplicationScoped
public class ReplyFeedbacks {

    public static final int MAX_NOTE = 500;

    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^\n\t]]");

    private final FeedbackStore store;
    private final OwnerSessions sessions;
    private final SessionTranscript transcript;
    private final SkillUses skills;
    private final SecretRedactor redactor;

    @Inject
    public ReplyFeedbacks(FeedbackStore store, OwnerSessions sessions, SessionTranscript transcript, SkillUses skills,
            SecretRedactor redactor) {
        this.store = store;
        this.sessions = sessions;
        this.transcript = transcript;
        this.skills = skills;
        this.redactor = redactor;
    }

    /** Saves the mark, in place of the one the turn had. */
    public ReplyFeedback mark(String sessionId, String turnId, Rating rating, String note) {
        String cleaned = clean(note);
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        ReplyFeedback feedback = find(sessionId, turnId).map(before -> before.changedTo(rating, cleaned, now))
                .orElseGet(() -> first(sessionId, turnId, rating, cleaned, now));
        store.save(feedback);
        return feedback;
    }

    /** Changes the rating alone, for a place that has no note to send: the note written elsewhere stays. */
    public ReplyFeedback rate(String sessionId, String turnId, Rating rating) {
        return mark(sessionId, turnId, rating, find(sessionId, turnId).map(ReplyFeedback::note).orElse(null));
    }

    public Optional<ReplyFeedback> find(String sessionId, String turnId) {
        return store.find(turnId).filter(feedback -> feedback.conversationId().equals(sessionId));
    }

    public void remove(String sessionId, String turnId) {
        find(sessionId, turnId).ifPresent(feedback -> store.delete(feedback.turnId()));
    }

    public List<ReplyFeedback> list(FeedbackQuery query) {
        return store.list(query);
    }

    private ReplyFeedback first(String sessionId, String turnId, Rating rating, String note, Instant now) {
        sessions.requireOpen(sessionId);
        List<ChatMessage> turn = transcript.answeredTurn(sessionId, turnId);
        if (turn.isEmpty()) {
            throw new UnknownTurnException(turnId);
        }
        return new ReplyFeedback(turnId, sessionId, rating, note, RecalledFacts.of((UserMessage) turn.getFirst()),
                List.copyOf(skills.loaded(turn)), now, now);
    }

    private String clean(String note) {
        if (note == null || note.isBlank()) {
            return null;
        }
        String cleaned = CONTROL.matcher(note).replaceAll("").strip();
        if (cleaned.length() > MAX_NOTE) {
            throw new IllegalArgumentException("note must be at most " + MAX_NOTE + " characters.");
        }
        return cleaned.isEmpty() ? null : redactor.redact(cleaned);
    }
}

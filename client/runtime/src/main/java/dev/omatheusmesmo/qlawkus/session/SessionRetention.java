package dev.omatheusmesmo.qlawkus.session;

import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import io.quarkus.logging.Log;

/**
 * Drops closed session records, with the feedback on their replies, that outlived
 * {@code qlawkus.agent.session.closed-retention-days}, on the same
 * schedule as archive purges.
 */
@ApplicationScoped
public class SessionRetention {

    private final AgentConfig config;
    private final SessionStore sessions;
    private final FeedbackStore feedback;

    @Inject
    public SessionRetention(AgentConfig config, SessionStore sessions, FeedbackStore feedback) {
        this.config = config;
        this.sessions = sessions;
        this.feedback = feedback;
    }

    public void purgeClosedSessions() {
        int days = config.session().closedRetentionDays();
        if (days <= 0) {
            return;
        }
        Instant cutoff = Instant.now().minus(days, ChronoUnit.DAYS);
        for (Session session : sessions.list(SessionStatus.CLOSED)) {
            if (session.closedAt() != null && session.closedAt().isBefore(cutoff)) {
                try {
                    feedback.deleteByConversation(session.id());
                    sessions.forgetRecorded(session.id());
                } catch (UncheckedIOException failure) {
                    Log.warnf(failure, "SessionRetention: failed to purge closed session id=%s", session.id());
                }
            }
        }
    }
}

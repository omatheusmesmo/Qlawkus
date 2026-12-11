package dev.omatheusmesmo.qlawkus.console.voice;

import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionOrigin;
import dev.omatheusmesmo.qlawkus.session.SessionRequest;
import dev.omatheusmesmo.qlawkus.session.SessionResolver;
import dev.omatheusmesmo.qlawkus.session.UnknownSessionException;
import tools.jackson.databind.ObjectMapper;
import dev.omatheusmesmo.qlawkus.agent.AgentStream;
import dev.omatheusmesmo.qlawkus.agent.ReplyLanguageResolver;
import dev.omatheusmesmo.qlawkus.messaging.transcription.VoiceTranscriptionService;
import io.quarkus.websockets.next.WebSocketConnection;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;

/**
 * Keeps the live voice sessions by connection id and enforces the per-owner limit at the moment a
 * socket opens. Each connection resolves its own conversation from the page that started it.
 */
@ApplicationScoped
public class VoiceSessions {

    private static final String TOO_MANY_SESSIONS =
            "{\"type\":\"error\",\"code\":\"too-many-sessions\"}";
    private static final String UNKNOWN_SESSION =
            "{\"type\":\"error\",\"code\":\"unknown-session\"}";

    private final Map<String, VoiceSession> sessions = new ConcurrentHashMap<>();
    private final VoiceSessionLimiter limiter;
    private final ScheduledExecutorService clock;
    private final SessionResolver sessionResolver;
    private final ConsoleVoiceConfig config;
    private final AgentStream agent;
    private final VoiceTranscriptionService transcriber;
    private final VoiceSpeech speech;
    private final ObjectMapper json;
    private final ReplyLanguageResolver languageResolver;
    private final VoiceReplyLanguageCheck replyLanguageCheck;

    @Inject
    public VoiceSessions(
            ConsoleVoiceConfig config,
            SessionResolver sessionResolver,
            AgentStream agent,
            VoiceTranscriptionService transcriber,
            VoiceSpeech speech,
            VoiceSessionLimiter limiter,
            ObjectMapper json,
            ReplyLanguageResolver languageResolver,
            VoiceReplyLanguageCheck replyLanguageCheck) {
        this.limiter = limiter;
        this.clock = Executors.newSingleThreadScheduledExecutor(daemon());
        this.sessionResolver = sessionResolver;
        this.config = config;
        this.agent = agent;
        this.transcriber = transcriber;
        this.speech = speech;
        this.json = json;
        this.languageResolver = languageResolver;
        this.replyLanguageCheck = replyLanguageCheck;
    }

    void open(WebSocketConnection connection, String owner, String sessionId) {
        if (!limiter.tryAcquire(owner)) {
            connection.sendTextAndAwait(TOO_MANY_SESSIONS);
            connection.closeAndAwait();
            return;
        }
        boolean handedOff = false;
        try {
            Session resolved;
            try {
                resolved = resolveVoiceSession(sessionId);
            } catch (UnknownSessionException unknown) {
                connection.sendTextAndAwait(UNKNOWN_SESSION);
                connection.closeAndAwait();
                return;
            }
            VoiceSession.Services services = servicesFor(resolved.id());
            VoiceSession session = new VoiceSession(connection.id(), owner, connection, services);
            sessions.put(connection.id(), session);
            handedOff = true;
            session.start();
        } finally {
            if (!handedOff) {
                limiter.release(owner);
            }
        }
    }

    void control(String connectionId, String text) {
        VoiceSession session = sessions.get(connectionId);
        if (session != null) {
            session.control(text);
        }
    }

    void audio(String connectionId, byte[] frame) {
        VoiceSession session = sessions.get(connectionId);
        if (session != null) {
            session.audio(frame);
        }
    }

    void closed(String connectionId) {
        VoiceSession session = sessions.remove(connectionId);
        if (session != null) {
            session.close("disconnected", false);
        }
    }

    @PreDestroy
    void shutdown() {
        sessions.values().forEach(session -> session.close("server-shutdown", false));
        sessions.clear();
        clock.shutdownNow();
    }

    private Session resolveVoiceSession(String sessionId) {
        SessionRequest request = SessionRequest.of(SessionOrigin.VOICE);
        if (sessionId != null && !sessionId.isBlank()) {
            request = request.inSession(sessionId.strip());
        }
        return sessionResolver.resolve(request);
    }

    private VoiceSession.Services servicesFor(String conversationId) {
        VoiceLanguages languages = new VoiceLanguages(speech.languages(), speech.defaultLanguage());
        String initialLanguage = VoiceLanguages.choice(config.language()).orElse(VoiceLanguages.AUTO);
        return new VoiceSession.Services(config, conversationId, agent, transcriber, speech, languages,
                initialLanguage, limiter, json, clock, languageResolver, replyLanguageCheck);
    }

    private static ThreadFactory daemon() {
        return runnable -> {
            Thread thread = new Thread(runnable, "console-voice-clock");
            thread.setDaemon(true);
            return thread;
        };
    }
}

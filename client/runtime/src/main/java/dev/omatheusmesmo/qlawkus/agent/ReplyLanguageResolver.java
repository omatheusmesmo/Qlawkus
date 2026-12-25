package dev.omatheusmesmo.qlawkus.agent;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import io.quarkus.logging.Log;
import io.smallrye.mutiny.infrastructure.Infrastructure;

/**
 * One language policy for all channels. The bounded cache contains codes only, never utterances.
 *
 * <p>
 * The decision is a model call, so a written turn waits for it only while the conversation has no language yet.
 * After that the turn starts with the language so far, which the prompt lets the model leave, and the decision runs
 * beside it for the next turn. Speech always waits: its voice is chosen by the language.
 */
@ApplicationScoped
public class ReplyLanguageResolver {
    private static final int MAX_CONVERSATIONS = 256;
    private final ReplyLanguageDecision decision;
    private final Executor background;
    private final Map<String, Settled> stable = new LinkedHashMap<>(16, 0.75f, true);
    private long asked;

    /** {@code order} counts the messages, so a decision that arrives late cannot replace the one of a newer message. */
    private record Settled(String language, long order) {
    }

    @Inject
    public ReplyLanguageResolver(ReplyLanguageDecision decision) {
        this(decision, task -> Infrastructure.getDefaultWorkerPool().execute(task));
    }

    ReplyLanguageResolver(ReplyLanguageDecision decision, Executor background) {
        this.decision = decision;
        this.background = background;
    }

    public AgentReplyStyle resolve(String conversation, String message, AgentReplyStyle requested) {
        return resolve(conversation, message, requested, null, List.of(), null);
    }

    public AgentReplyStyle resolve(String conversation, String message, AgentReplyStyle requested,
            String recognizerHint, List<String> choices, String fallback) {
        if (requested.language() != null) {
            remember(conversation, requested.language(), nextOrder());
            return requested;
        }
        String previous = settledLanguage(conversation);
        long order = nextOrder();
        if (previous != null && requested.format() == AgentReplyStyle.Format.TEXT && recognizerHint == null
                && choices.isEmpty()) {
            decideLater(conversation, message, previous, fallback, order);
            return new AgentReplyStyle(requested.format(), previous, false);
        }
        String selected = null;
        try {
            selected = normalize(decision.decide(message, normalize(recognizerHint), previous, choices, fallback));
        } catch (RuntimeException failure) {
            Log.debug("Reply language decision unavailable; retaining the shared prompt policy");
        }
        if (selected == null || !choices.isEmpty() && !choices.contains(selected)) {
            selected = normalize(recognizerHint);
            if (selected == null)
                selected = normalize(fallback);
            if (selected != null && !choices.isEmpty() && !choices.contains(selected))
                selected = null;
        }
        // An unknown decision never forces a stale language onto a new, differently worded request.
        if (selected != null)
            remember(conversation, selected, order);
        return new AgentReplyStyle(requested.format(), selected);
    }

    private void decideLater(String conversation, String message, String previous, String fallback, long order) {
        try {
            background.execute(() -> {
                try {
                    String selected = normalize(decision.decide(message, null, previous, List.of(), fallback));
                    synchronized (stable) {
                        if (selected != null && stable.containsKey(conversation)) {
                            remember(conversation, selected, order);
                        }
                    }
                } catch (RuntimeException failure) {
                    Log.debug("Reply language decision unavailable; the conversation keeps its language");
                }
            });
        } catch (RuntimeException rejected) {
            Log.debug("Reply language decision not started; the conversation keeps its language");
        }
    }

    public void forget(String conversation) {
        synchronized (stable) {
            stable.remove(conversation);
        }
    }

    /** The language of a finished reply, classified without changing the conversation's settled language. */
    public String detectReplyLanguage(String conversation, String replyText) {
        if (replyText == null || replyText.isBlank())
            return null;
        String previous = settledLanguage(conversation);
        try {
            return normalize(decision.decide(replyText, null, previous, List.of(), null));
        } catch (RuntimeException failure) {
            Log.debug("Reply language detection unavailable for the reply");
            return null;
        }
    }

    public String settledLanguage(String conversation) {
        synchronized (stable) {
            Settled settled = stable.get(conversation);
            return settled == null ? null : settled.language();
        }
    }

    private long nextOrder() {
        synchronized (stable) {
            return ++asked;
        }
    }

    private void remember(String conversation, String language, long order) {
        if (conversation == null)
            return;
        synchronized (stable) {
            Settled settled = stable.get(conversation);
            if (settled != null && settled.order() > order)
                return;
            stable.put(conversation, new Settled(language, order));
            if (stable.size() > MAX_CONVERSATIONS)
                stable.remove(stable.keySet().iterator().next());
        }
    }

    private static String normalize(String code) {
        if (code == null || code.length() > 35)
            return null;
        String normalized = code.trim().toLowerCase(Locale.ROOT);
        if (!normalized.matches("[a-z]{2,3}(?:[-_][a-z0-9]{2,8}+)*+"))
            return null;
        int separator = normalized.indexOf('-');
        if (separator < 0)
            separator = normalized.indexOf('_');
        return separator < 0 ? normalized : normalized.substring(0, separator);
    }
}

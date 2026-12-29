package dev.omatheusmesmo.qlawkus.agent;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import io.quarkus.logging.Log;

/**
 * One language policy for all channels.
 *
 * <p>
 * The prompt tells the model to answer in the language of the owner's message, and {@link WrittenLanguage} tells that
 * language without a call to the model when the message is clear. A model goes on in the language of the conversation
 * when the owner changes it, so {@link #changeNote} names the new one. When the message is not clear it is kept, and
 * {@link #settledLanguage} asks the model about it only when something needs the code, such as the text of an approval
 * card. A {@link ProgramMessage} is not kept, because its text
 * is not the owner's: the model follows the owner's own words in the conversation. Speech always decides: its voice is chosen
 * by the language.
 */
@ApplicationScoped
public class ReplyLanguageResolver {
    private static final int MAX_CONVERSATIONS = 256;
    private static final int MAX_MESSAGE_CHARS = 2000;
    private final ReplyLanguageDecision decision;
    private final WrittenLanguage writtenLanguage;
    private final Map<String, Known> conversations = new LinkedHashMap<>(16, 0.75f, true);

    /**
     * The last language decided, the written message that came after it, which nothing has asked about yet, whether
     * the owner changed the language in this conversation, and whether the language is only a guess. A guess gives a
     * card its words and lets the next change be noticed, and it is never told to a model or to the detector, which
     * would take it for the language of the conversation.
     */
    private record Known(String language, String undecided, boolean changed, boolean guess) {

        private static final Known NOTHING = new Known(null, null, false, false);

        Known decided(String code) {
            return new Known(code, null, changed || language != null && !language.equals(code), false);
        }

        Known undecided(String message) {
            return new Known(language, message, changed, guess);
        }

        Known guessed(String code) {
            return new Known(code, null, changed, true);
        }

        String settled() {
            return guess ? null : language;
        }
    }

    @Inject
    public ReplyLanguageResolver(ReplyLanguageDecision decision, WrittenLanguage writtenLanguage) {
        this.decision = decision;
        this.writtenLanguage = writtenLanguage;
    }

    public AgentReplyStyle resolve(String conversation, String message, AgentReplyStyle requested) {
        return resolve(conversation, message, requested, null, List.of(), null);
    }

    public AgentReplyStyle resolve(String conversation, String message, AgentReplyStyle requested,
            String recognizerHint, List<String> choices, String fallback) {
        if (requested.language() != null) {
            remember(conversation, requested.language());
            return requested;
        }
        String previous = settled(conversation);
        if (requested.format() == AgentReplyStyle.Format.TEXT && recognizerHint == null && choices.isEmpty()) {
            return written(conversation, message, requested);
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
            remember(conversation, selected);
        return new AgentReplyStyle(requested.format(), selected);
    }

    /** The language decided before is not named: nothing has told it apart from the language of this message. */
    private AgentReplyStyle written(String conversation, String message, AgentReplyStyle requested) {
        if (message == null || message.isBlank()) {
            return requested;
        }
        if (ProgramMessage.of(message).isPresent()) {
            Known known = known(conversation);
            return known == null || known.settled() == null || known.undecided() != null ? requested
                    : new AgentReplyStyle(requested.format(), known.settled(), false);
        }
        String said = message.substring(0, Math.min(message.length(), MAX_MESSAGE_CHARS));
        Known known = Objects.requireNonNullElse(known(conversation), Known.NOTHING);
        keep(conversation, writtenLanguage.of(said, known.settled()).map(known::decided)
                .orElseGet(() -> known.undecided(said)));
        return requested;
    }

    /**
     * What to tell the model in a conversation where the owner changed the language, or empty. A message that is not
     * clear names none: a greeting may be the owner back in the language of before. It states the fact and gives no order,
     * because an order overruled an owner who had asked for replies in one language whatever they write in.
     */
    public String changeNote(String conversation) {
        Known known = known(conversation);
        if (known == null || !known.changed() || known.undecided() != null) {
            return "";
        }
        String language = Locale.forLanguageTag(known.language()).getDisplayLanguage(Locale.ENGLISH);
        return "The owner now writes in %s, and wrote in another language before.".formatted(language);
    }

    public void forget(String conversation) {
        synchronized (conversations) {
            conversations.remove(conversation);
        }
    }

    /** The language of a finished reply, classified without changing the conversation's settled language. */
    public String detectReplyLanguage(String conversation, String replyText) {
        if (replyText == null || replyText.isBlank())
            return null;
        String previous = settled(conversation);
        try {
            return normalize(decision.decide(replyText, null, previous, List.of(), null));
        } catch (RuntimeException failure) {
            Log.debug("Reply language detection unavailable for the reply");
            return null;
        }
    }

    /**
     * The language of the conversation, deciding now on its last written message when nothing has yet. That is a call
     * to the model, so a page that shows many conversations asks {@link #lastDecided}. When the model names none and
     * nothing was settled before, it is the best guess of {@link WrittenLanguage}.
     */
    public String settledLanguage(String conversation) {
        Known known = known(conversation);
        if (known == null || known.undecided() == null) {
            return known == null ? null : known.language();
        }
        String selected = null;
        boolean failed = false;
        try {
            selected = normalize(decision.decide(known.undecided(), null, known.settled(), List.of(), null));
        } catch (RuntimeException failure) {
            Log.debug("Reply language decision unavailable; the conversation keeps its language");
            failed = true;
        }
        Known answered = selected != null ? known.decided(selected) : withoutTheModel(known, failed);
        synchronized (conversations) {
            conversations.replace(conversation, known, answered);
        }
        return answered.language();
    }

    /** A language settled before stands, and a failed call about it is made again for the next card. */
    private Known withoutTheModel(Known known, boolean failed) {
        if (known.settled() != null) {
            return failed ? known : known.decided(known.language());
        }
        return writtenLanguage.likely(known.undecided()).map(known::guessed).orElse(known);
    }

    /** The last language decided for the conversation, or {@code null}. Never calls the model. */
    public String lastDecided(String conversation) {
        Known known = known(conversation);
        return known == null ? null : known.language();
    }

    private String settled(String conversation) {
        Known known = known(conversation);
        return known == null ? null : known.settled();
    }

    private Known known(String conversation) {
        synchronized (conversations) {
            return conversations.get(conversation);
        }
    }

    private void remember(String conversation, String language) {
        keep(conversation, Objects.requireNonNullElse(known(conversation), Known.NOTHING).decided(language));
    }

    private void keep(String conversation, Known known) {
        if (conversation == null)
            return;
        synchronized (conversations) {
            conversations.put(conversation, known);
            if (conversations.size() > MAX_CONVERSATIONS)
                conversations.remove(conversations.keySet().iterator().next());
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

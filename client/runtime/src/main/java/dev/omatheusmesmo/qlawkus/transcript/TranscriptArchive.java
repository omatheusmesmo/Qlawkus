package dev.omatheusmesmo.qlawkus.transcript;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessageType;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.dto.TranscriptHit;
import dev.omatheusmesmo.qlawkus.dto.TranscriptPage;
import dev.omatheusmesmo.qlawkus.export.InstanceSecrets;
import dev.omatheusmesmo.qlawkus.session.SessionTranscript;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactListing;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.TranscriptScan;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

/**
 * What the owner and the agent said in past conversations, found by the words in it and without the embedding model.
 * What the agent said to itself, in a background task or a heartbeat, is left out. Secrets are masked on the way out,
 * and a search finds nothing by a secret that is masked.
 */
@ApplicationScoped
public class TranscriptArchive {

    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 200;

    private static final String USER = ChatMessageType.USER.name() + ":";
    private static final String AI = ChatMessageType.AI.name() + ":";

    private final FactStore facts;
    private final SecretRedactor redactor;
    private final InstanceSecrets secrets;

    @Inject
    TranscriptArchive(FactStore facts, SecretRedactor redactor, InstanceSecrets secrets) {
        this.facts = facts;
        this.redactor = redactor;
        this.secrets = secrets;
    }

    /**
     * @param cursor the {@code nextCursor} of the page before, or {@code null} for the first one
     * @throws IllegalArgumentException when the query, the limit or the cursor cannot be used
     */
    public TranscriptPage search(TranscriptQuery query, int limit, String cursor) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new IllegalArgumentException("limit must be between 1 and " + MAX_LIMIT);
        }
        List<Found> found = new ArrayList<>();
        walk(query, false, TranscriptCursor.read(cursor), message -> {
            found.add(message);
            return found.size() <= limit;
        });
        List<Found> page = found.subList(0, Math.min(limit, found.size()));
        return new TranscriptPage(page.stream().map(Found::hit).toList(),
                found.size() > limit ? TranscriptCursor.write(page.getLast().position()) : null);
    }

    /** Hands over every message that matches, oldest first, until the reader returns {@code false}. */
    void read(TranscriptQuery query, Predicate<TranscriptHit> reader) {
        walk(query, true, null, message -> reader.test(message.hit()));
    }

    private record Found(TranscriptScan.Position position, TranscriptHit hit) {
    }

    private void walk(TranscriptQuery query, boolean oldestFirst, TranscriptScan.Position after, Predicate<Found> reader) {
        TranscriptMatcher matcher = TranscriptMatcher.of(query.text());
        Collection<String> known = secrets.byName().values();
        facts.transcripts(query.scan(oldestFirst, after), message -> {
            TranscriptHit hit = hit(message);
            if (hit == null || query.role() != null && !query.role().equals(hit.role()) || !matcher.matches(hit.text())) {
                return true;
            }
            String shown = redactor.redactWith(hit.text(), known);
            if (!shown.equals(hit.text()) && !matcher.matches(shown)) {
                return true;
            }
            return reader.test(new Found(message.position(), new TranscriptHit(hit.id(), hit.sessionId(), hit.role(),
                    hit.at(), hit.origin(), shown)));
        });
    }

    /** The message without the role in front of it, or {@code null} when nobody said it to anybody. */
    private static TranscriptHit hit(TranscriptScan.Message message) {
        boolean fromUser = message.text().startsWith(USER);
        if (!fromUser && !message.text().startsWith(AI) || ConversationId.SYSTEM.equals(message.session())
                || ConversationId.isUnattended(message.session())) {
            return null;
        }
        String said = message.text().substring((fromUser ? USER : AI).length());
        String text = fromUser ? SessionTranscript.withoutSummary(said) : said.strip();
        return text.isEmpty() ? null
                : new TranscriptHit(FactChunker.factId(message.text()), message.session(),
                        fromUser ? TranscriptQuery.USER : TranscriptQuery.ASSISTANT,
                        FactListing.instant(message.position().at()), message.origin(), text);
    }
}

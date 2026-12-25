package dev.omatheusmesmo.qlawkus.store.markdown;

import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageDeserializer;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.cognition.RecalledMemory;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.session.SessionRetention;
import dev.omatheusmesmo.qlawkus.store.ChatMessageJson;
import dev.omatheusmesmo.qlawkus.store.MessagesAppendedEvent;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryReconciler;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryReconciler.Entry;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryReconciler.Kept;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryReconciler.Reconciled;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownWorkingMemoryFiles.StoredMessage;
import io.quarkus.arc.DefaultBean;

/**
 * Markdown-backed {@link WorkingMemoryStore} (and langchain4j {@link ChatMemoryStore}). Each
 * conversation is an append-only {@code <memoryId>.jsonl} log under
 * {@code qlawkus.agent.working-memory.root}; no database. The 40-message window is applied by
 * langchain4j on read, not here.
 *
 * <p>
 * This is the {@code @DefaultBean} working-memory store, so it backs the agent whenever no
 * Postgres backend is on the classpath (the database-free distribution). When the
 * qlawkus-cognition-pgvector extension is present its non-default {@code PgWorkingMemoryStore} /
 * {@code HybridWorkingMemoryStore} override this one. For the default to apply to the
 * {@link ChatMemoryStore} type, {@code ClientProcessor} vetoes the upstream
 * {@code @DefaultBean InMemoryChatMemoryStore} so there is a single default.
 */
@ApplicationScoped
@DefaultBean
public class MarkdownWorkingMemoryStore implements WorkingMemoryStore, ChatMemoryStore {

    private final MarkdownWorkingMemoryFiles files;
    private final Event<MessagesAppendedEvent> messagesAppended;
    private final Instance<SessionRetention> sessionRetention;

    @Inject
    public MarkdownWorkingMemoryStore(
            AgentConfig config,
            Event<MessagesAppendedEvent> messagesAppended,
            Instance<SessionRetention> sessionRetention) {
        this(config.workingMemory().root(), messagesAppended, sessionRetention);
    }

    public MarkdownWorkingMemoryStore(String root, Event<MessagesAppendedEvent> messagesAppended) {
        this(root, messagesAppended, null);
    }

    MarkdownWorkingMemoryStore(
            String root,
            Event<MessagesAppendedEvent> messagesAppended,
            Instance<SessionRetention> sessionRetention) {
        this.files = new MarkdownWorkingMemoryFiles(Path.of(root));
        this.messagesAppended = messagesAppended;
        this.sessionRetention = sessionRetention;
    }

    @Override
    public List<ChatMessage> getMessages(String memoryId) {
        return files.read(memoryId).stream()
                .map(StoredMessage::messageJson)
                .map(ChatMessageDeserializer::messageFromJson)
                .toList();
    }

    @Override
    public void updateMessages(String memoryId, List<ChatMessage> incoming) {
        List<ChatMessage> messages = RecalledMemory.withoutRecall(incoming);
        List<Entry> existing = files.read(memoryId).stream()
                .map(stored -> new Entry(stored.createdAt(), stored.messageJson()))
                .toList();
        List<String> incomingJson = messages.stream().map(ChatMessageJson::serialize).toList();
        Instant now = Instant.now();
        Reconciled reconciled = WorkingMemoryReconciler.reconcile(existing, incomingJson, now);

        if (reconciled.appendOnly()) {
            List<String> tail = incomingJson.subList(existing.size(), incomingJson.size());
            files.append(memoryId, tail);
        } else {
            if (!reconciled.evicted().isEmpty()
                    && !ConversationId.isUnattended(memoryId)
                    && !ConversationId.isArchived(memoryId)) {
                purgeExpiredArchives(now);
                files.appendStored(ConversationId.archived(memoryId, now), toStoredEntries(reconciled.evicted()));
            }
            files.replaceStored(memoryId, toStoredKept(reconciled.kept()));
        }

        List<ChatMessage> appended = reconciled.appendedIncomingIndices().stream()
                .map(messages::get)
                .toList();
        publishAppended(memoryId, appended, true);
    }

    private static List<StoredMessage> toStoredEntries(List<Entry> entries) {
        return entries.stream().map(entry -> new StoredMessage(entry.createdAt(), entry.json())).toList();
    }

    private static List<StoredMessage> toStoredKept(List<Kept> entries) {
        return entries.stream().map(entry -> new StoredMessage(entry.createdAt(), entry.json())).toList();
    }

    @Override
    public void appendMessages(String memoryId, List<ChatMessage> incoming, boolean completesTurn) {
        if (incoming.isEmpty()) {
            return;
        }
        List<ChatMessage> messages = RecalledMemory.withoutRecall(incoming);
        List<String> tail = messages.stream().map(ChatMessageJson::serialize).toList();
        files.append(memoryId, tail);
        publishAppended(memoryId, messages, completesTurn);
    }

    private void publishAppended(String memoryId, List<ChatMessage> appended, boolean completesTurn) {
        if (!appended.isEmpty() && messagesAppended != null) {
            messagesAppended.fireAsync(new MessagesAppendedEvent(memoryId, appended, completesTurn));
        }
    }

    @Override
    public void deleteMessages(String memoryId) {
        files.delete(memoryId);
    }

    @Override
    public void archiveMessages(String memoryId) {
        Instant now = Instant.now();
        purgeExpiredArchives(now);
        if (files.exists(memoryId)) {
            files.move(memoryId, ConversationId.archived(memoryId, now));
        }
        if (sessionRetention != null && sessionRetention.isResolvable()) {
            sessionRetention.get().purgeClosedSessions();
        }
    }

    private void purgeExpiredArchives(Instant now) {
        files.listMemoryIds().stream()
                .filter(id -> ConversationId.archivedAt(id).map(at -> at.isBefore(now.minus(ARCHIVE_RETENTION))).orElse(false))
                .forEach(files::delete);
    }

    @Override
    public Instant lastActivity(String memoryId) {
        List<StoredMessage> stored = files.read(memoryId);
        return stored.isEmpty() ? null : stored.get(stored.size() - 1).createdAt();
    }

    @Override
    public List<ChatMessage> findByDateRange(LocalDate date) {
        Instant start = date.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant end = date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        return files.listMemoryIds().stream()
                .filter(memoryId -> !ConversationId.isCrew(memoryId))
                .sorted(Comparator.comparing(memoryId -> ConversationId.archivedAt(memoryId).orElse(Instant.MAX)))
                .flatMap(memoryId -> files.read(memoryId).stream()
                        .filter(m -> !m.createdAt().isBefore(start) && m.createdAt().isBefore(end)))
                .sorted(Comparator.comparing(StoredMessage::createdAt))
                .map(StoredMessage::messageJson)
                .map(ChatMessageDeserializer::messageFromJson)
                .toList();
    }

    @Override
    public long count() {
        return files.count();
    }

    @Override
    public void purgeAll() {
        files.deleteAll();
    }

    @Override
    public List<ChatMessage> getMessages(Object memoryId) {
        return getMessages(memoryId.toString());
    }

    @Override
    public void updateMessages(Object memoryId, List<ChatMessage> messages) {
        updateMessages(memoryId.toString(), messages);
    }

    @Override
    public void deleteMessages(Object memoryId) {
        deleteMessages(memoryId.toString());
    }

    @Override
    public void verifyWritable() {
        files.verifyWritable();
    }
}

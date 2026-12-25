package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Instance;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.cognition.RecalledMemory;
import dev.omatheusmesmo.qlawkus.session.SessionRetention;
import dev.omatheusmesmo.qlawkus.store.ChatMessageJson;
import dev.omatheusmesmo.qlawkus.store.MessagesAppendedEvent;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryReconciler;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryReconciler.Entry;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryReconciler.Kept;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryReconciler.Reconciled;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;

@ApplicationScoped
@Typed(PgWorkingMemoryStore.class)
public class PgWorkingMemoryStore implements WorkingMemoryStore, ChatMemoryStore {

    private final PgWriteProbe writeProbe;
    private final Event<MessagesAppendedEvent> messagesAppended;
    private final Instance<SessionRetention> sessionRetention;

    /** For the client proxy of {@link HybridWorkingMemoryStore}, which needs one in its superclass. */
    protected PgWorkingMemoryStore() {
        this(null, null, null);
    }

    @Inject
    public PgWorkingMemoryStore(PgWriteProbe writeProbe, Event<MessagesAppendedEvent> messagesAppended,
            Instance<SessionRetention> sessionRetention) {
        this.writeProbe = writeProbe;
        this.messagesAppended = messagesAppended;
        this.sessionRetention = sessionRetention;
    }

    @Override
    @Transactional
    public List<ChatMessage> getMessages(String memoryId) {
        return ChatMessageEntity.findByMemoryIdOrdered(memoryId)
                .stream()
                .map(ChatMessageEntity::toChatMessage)
                .toList();
    }

    @Override
    @Transactional
    public void updateMessages(String memoryId, List<ChatMessage> incoming) {
        List<ChatMessage> messages = RecalledMemory.withoutRecall(incoming);
        List<ChatMessageEntity> existing = ChatMessageEntity.findByMemoryIdOrdered(memoryId);
        List<Entry> existingEntries = existing.stream()
                .map(row -> new Entry(row.createdAt, row.jsonWithType()))
                .toList();
        List<String> incomingJson = messages.stream().map(ChatMessageJson::serialize).toList();
        Instant now = Instant.now();
        Reconciled reconciled = WorkingMemoryReconciler.reconcile(existingEntries, incomingJson, now);

        if (reconciled.appendOnly()) {
            for (int idx : reconciled.appendedIncomingIndices()) {
                ChatMessageEntity.fromChatMessage(memoryId, messages.get(idx), now).persist();
            }
        } else {
            rewriteDivergent(memoryId, existing, messages, reconciled, now);
        }

        List<ChatMessage> appended = reconciled.appendedIncomingIndices().stream()
                .map(messages::get)
                .toList();
        publishAppended(memoryId, appended, true);
    }

    private void rewriteDivergent(
            String memoryId,
            List<ChatMessageEntity> existing,
            List<ChatMessage> messages,
            Reconciled reconciled,
            Instant now) {
        Set<Integer> matchedExisting = reconciled.kept().stream()
                .map(Kept::existingIndex)
                .filter(idx -> idx >= 0)
                .collect(Collectors.toSet());
        boolean archiveEvicted = !reconciled.evicted().isEmpty()
                && !ConversationId.isUnattended(memoryId)
                && !ConversationId.isArchived(memoryId);
        String archiveId = archiveEvicted ? ConversationId.archived(memoryId, now) : null;
        if (archiveEvicted) {
            purgeExpiredArchives(now);
        }

        for (int i = 0; i < existing.size(); i++) {
            if (!matchedExisting.contains(i)) {
                ChatMessageEntity evicted = existing.get(i);
                if (archiveEvicted && !(i == 0 && reconciled.promptReplaced())) {
                    evicted.memoryId = archiveId;
                } else {
                    evicted.delete();
                }
            }
        }

        if (reconciled.survivingInOrderWithoutPrecedingNew()) {
            for (int idx : reconciled.appendedIncomingIndices()) {
                ChatMessageEntity.fromChatMessage(memoryId, messages.get(idx), now).persist();
            }
        } else {
            for (int idx : matchedExisting) {
                existing.get(idx).delete();
            }
            ChatMessageEntity.flush();
            for (Kept entry : reconciled.kept()) {
                ChatMessageEntity.fromChatMessage(memoryId, messages.get(entry.incomingIndex()), entry.createdAt()).persist();
            }
        }
    }

    @Override
    @Transactional
    public void appendMessages(String memoryId, List<ChatMessage> incoming, boolean completesTurn) {
        if (incoming.isEmpty()) {
            return;
        }
        List<ChatMessage> messages = RecalledMemory.withoutRecall(incoming);
        for (ChatMessage message : messages) {
            ChatMessageEntity.fromChatMessage(memoryId, message).persist();
        }
        publishAppended(memoryId, messages, completesTurn);
    }

    private void publishAppended(String memoryId, List<ChatMessage> appended, boolean completesTurn) {
        if (!appended.isEmpty()) {
            messagesAppended.fireAsync(new MessagesAppendedEvent(memoryId, appended, completesTurn));
        }
    }

    @Override
    @Transactional
    public void deleteMessages(String memoryId) {
        ChatMessageEntity.deleteByMemoryId(memoryId);
    }

    @Override
    @Transactional
    public void archiveMessages(String memoryId) {
        Instant now = Instant.now();
        purgeExpiredArchives(now);
        ChatMessageEntity.renameMemoryId(memoryId, ConversationId.archived(memoryId, now));
        if (sessionRetention.isResolvable()) {
            sessionRetention.get().purgeClosedSessions();
        }
    }

    private static void purgeExpiredArchives(Instant now) {
        ChatMessageEntity.findArchivedMemoryIds().stream()
                .filter(id -> ConversationId.archivedAt(id).map(at -> at.isBefore(now.minus(ARCHIVE_RETENTION))).orElse(false))
                .forEach(ChatMessageEntity::deleteByMemoryId);
    }

    @Override
    @Transactional
    public Instant lastActivity(String memoryId) {
        return ChatMessageEntity.findLatestTimestamp(memoryId);
    }

    @Override
    @Transactional
    public List<ChatMessage> findByDateRange(LocalDate date) {
        return ChatMessageEntity.findByDateRange(date)
                .stream()
                .map(ChatMessageEntity::toChatMessage)
                .toList();
    }

    @Override
    @Transactional
    public long count() {
        return ChatMessageEntity.count();
    }

    @Override
    @Transactional
    public void purgeAll() {
        ChatMessageEntity.deleteAll();
    }

    @Override
    @Transactional
    public List<ChatMessage> getMessages(Object memoryId) {
        return getMessages(memoryId.toString());
    }

    @Override
    @Transactional
    public void updateMessages(Object memoryId, List<ChatMessage> messages) {
        updateMessages(memoryId.toString(), messages);
    }

    @Override
    @Transactional
    public void deleteMessages(Object memoryId) {
        deleteMessages(memoryId.toString());
    }

    @Override
    public void verifyWritable() {
        writeProbe.verify(PgWriteProbe.Table.CHAT_MESSAGES);
    }
}

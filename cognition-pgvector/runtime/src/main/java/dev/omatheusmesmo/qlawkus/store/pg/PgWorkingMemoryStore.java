package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.cognition.RecalledMemory;
import dev.omatheusmesmo.qlawkus.store.ChatMessageJson;
import dev.omatheusmesmo.qlawkus.store.MessagesAppendedEvent;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;

@ApplicationScoped
@Typed(PgWorkingMemoryStore.class)
public class PgWorkingMemoryStore implements WorkingMemoryStore, ChatMemoryStore {

    @Inject
    PgWriteProbe writeProbe;

    @Inject
    Event<MessagesAppendedEvent> messagesAppended;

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
        Set<String> existingJson = existing.stream().map(ChatMessageEntity::jsonWithType).collect(Collectors.toSet());

        if (isAppendOf(existing, messages)) {
            for (ChatMessage message : messages.subList(existing.size(), messages.size())) {
                ChatMessageEntity.fromChatMessage(memoryId, message).persist();
            }
        } else {
            ChatMessageEntity.deleteByMemoryId(memoryId);
            for (ChatMessage message : messages) {
                ChatMessageEntity.fromChatMessage(memoryId, message).persist();
            }
        }

        List<ChatMessage> appended = messages.stream()
                .filter(m -> !existingJson.contains(ChatMessageJson.serialize(m)))
                .toList();
        publishAppended(memoryId, appended, true);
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

    /**
     * True when {@code incoming} is the already-stored history plus new trailing messages.
     * In that common case only the new messages are persisted, preserving the original
     * {@code createdAt} of existing rows (which the episodic consolidator relies on) and
     * avoiding a full rewrite every turn. A divergence (e.g. memory-window eviction) falls
     * back to a full replace.
     */
    private static boolean isAppendOf(List<ChatMessageEntity> existing, List<ChatMessage> incoming) {
        if (incoming.size() < existing.size()) {
            return false;
        }
        for (int i = 0; i < existing.size(); i++) {
            String incomingJson = ChatMessageJson.serialize(incoming.get(i));
            if (!existing.get(i).jsonWithType().equals(incomingJson)) {
                return false;
            }
        }
        return true;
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
        ChatMessageEntity.findArchivedMemoryIds().stream()
                .filter(id -> ConversationId.archivedAt(id).map(at -> at.isBefore(now.minus(ARCHIVE_RETENTION))).orElse(false))
                .forEach(ChatMessageEntity::deleteByMemoryId);
        ChatMessageEntity.renameMemoryId(memoryId, ConversationId.archived(memoryId, now));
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

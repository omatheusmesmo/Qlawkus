package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageDeserializer;
import dev.langchain4j.data.message.ChatMessageType;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.store.ChatMessageJson;
import io.quarkus.hibernate.orm.panache.PanacheEntityBase;

@Entity
public class ChatMessageEntity extends PanacheEntityBase {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    public Long id;

    @Column(nullable = false)
    public String memoryId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    public ChatMessageType type;

    @Column(columnDefinition = "TEXT", nullable = false)
    public String content;

    @Column(nullable = false)
    public Instant createdAt;

    public static List<ChatMessageEntity> findByMemoryIdOrdered(String memoryId) {
        return list("memoryId = ?1 order by id", memoryId);
    }

    public static long deleteByMemoryId(String memoryId) {
        return delete("memoryId = ?1", memoryId);
    }

    /** Distinct conversation ids with stored messages, for reconciling/migrating working memory. */
    @SuppressWarnings("unchecked")
    public static List<String> distinctMemoryIds() {
        return getEntityManager()
                .createQuery("SELECT DISTINCT m.memoryId FROM ChatMessageEntity m")
                .getResultList();
    }

    /** Moves every message of {@code from} to {@code to}, keeping their timestamps. */
    public static long renameMemoryId(String from, String to) {
        return update("memoryId = ?1 where memoryId = ?2", to, from);
    }

    /** Distinct ids of the archived conversations. */
    @SuppressWarnings("unchecked")
    public static List<String> findArchivedMemoryIds() {
        return getEntityManager()
                .createQuery("SELECT DISTINCT m.memoryId FROM ChatMessageEntity m WHERE m.memoryId LIKE :prefix")
                .setParameter("prefix", ConversationId.ARCHIVED_PREFIX + "%")
                .getResultList();
    }

    public static Instant findLatestTimestamp(String memoryId) {
        ChatMessageEntity latest = find("memoryId = ?1 order by createdAt desc", memoryId).firstResult();
        return latest != null ? latest.createdAt : null;
    }

    public static String findLatestMemoryId() {
        ChatMessageEntity latest = find("id is not null order by id desc").firstResult();
        return latest != null ? latest.memoryId : null;
    }

    public static List<ChatMessageEntity> findByDateRange(LocalDate date) {
        Instant start = date.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant end = date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        return list("createdAt >= ?1 and createdAt < ?2 and memoryId not like ?3 order by createdAt, id", start, end,
                ConversationId.CREW_PREFIX + "%");
    }

    @PrePersist
    void persistCreatedAt() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
    }

    public static ChatMessageEntity fromChatMessage(String memoryId, ChatMessage message) {
        return fromChatMessage(memoryId, message, null);
    }

    /** Creates a new message entity, using {@code createdAt} when supplied or leaving it for {@code @PrePersist}. */
    public static ChatMessageEntity fromChatMessage(String memoryId, ChatMessage message, Instant createdAt) {
        ChatMessageEntity entity = new ChatMessageEntity();
        entity.memoryId = memoryId;
        entity.type = message.type();
        entity.content = ChatMessageJson.serialize(message);
        entity.createdAt = createdAt;
        return entity;
    }

    public ChatMessage toChatMessage() {
        return ChatMessageDeserializer.messageFromJson(jsonWithType());
    }

    String jsonWithType() {
        return ChatMessageJson.withType(content, type);
    }
}

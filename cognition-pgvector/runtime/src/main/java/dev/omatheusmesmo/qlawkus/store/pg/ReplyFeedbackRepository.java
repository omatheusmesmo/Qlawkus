package dev.omatheusmesmo.qlawkus.store.pg;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import dev.omatheusmesmo.qlawkus.feedback.FeedbackQuery;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;
import dev.omatheusmesmo.qlawkus.store.markdown.ReplyFeedbackJson;

@ApplicationScoped
public class ReplyFeedbackRepository {

    private static final String LAST_CHANGED_FIRST = " order by updatedAt desc, turnId";

    @Transactional
    public Optional<ReplyFeedback> find(String turnId) {
        return ReplyFeedbackEntity.<ReplyFeedbackEntity> findByIdOptional(turnId).map(ReplyFeedbackRepository::read);
    }

    @Transactional
    public Map<String, ReplyFeedback> findAll(Collection<String> turnIds) {
        if (turnIds.isEmpty()) {
            return Map.of();
        }
        return ReplyFeedbackEntity.<ReplyFeedbackEntity> list("turnId in ?1", turnIds).stream()
                .map(ReplyFeedbackRepository::read)
                .collect(Collectors.toMap(ReplyFeedback::turnId, Function.identity()));
    }

    @Transactional
    public List<ReplyFeedback> list(FeedbackQuery query) {
        Instant since = query.since() == null ? Instant.EPOCH : query.since();
        var found = query.rating() == null
                ? ReplyFeedbackEntity.<ReplyFeedbackEntity> find("updatedAt >= ?1" + LAST_CHANGED_FIRST, since)
                : ReplyFeedbackEntity.<ReplyFeedbackEntity> find("updatedAt >= ?1 and rating = ?2" + LAST_CHANGED_FIRST,
                        since, query.rating());
        return found.page(0, query.limit()).stream().map(ReplyFeedbackRepository::read).toList();
    }

    @Transactional
    public List<ReplyFeedback> listAll() {
        return ReplyFeedbackEntity.<ReplyFeedbackEntity> find("from ReplyFeedbackEntity" + LAST_CHANGED_FIRST).stream()
                .map(ReplyFeedbackRepository::read).toList();
    }

    /** One statement, so two marks made at the same moment do not collide on a turn that had none. */
    @Transactional
    public void save(ReplyFeedback feedback) {
        ReplyFeedbackEntity.getEntityManager().createNativeQuery("""
                INSERT INTO reply_feedback (turn_id, conversation_id, rating, body, updated_at)
                VALUES (?1, ?2, ?3, ?4, ?5)
                ON CONFLICT (turn_id) DO UPDATE
                SET conversation_id = EXCLUDED.conversation_id, rating = EXCLUDED.rating, body = EXCLUDED.body,
                    updated_at = EXCLUDED.updated_at""")
                .setParameter(1, feedback.turnId())
                .setParameter(2, feedback.conversationId())
                .setParameter(3, feedback.rating().name())
                .setParameter(4, ReplyFeedbackJson.write(feedback))
                .setParameter(5, feedback.updatedAt())
                .executeUpdate();
    }

    @Transactional
    public boolean delete(String turnId) {
        return ReplyFeedbackEntity.deleteById(turnId);
    }

    @Transactional
    public void deleteByConversation(String conversationId) {
        ReplyFeedbackEntity.delete("conversationId", conversationId);
    }

    @Transactional
    public void deleteAll() {
        ReplyFeedbackEntity.deleteAll();
    }

    private static ReplyFeedback read(ReplyFeedbackEntity entity) {
        return ReplyFeedbackJson.read(entity.body);
    }
}

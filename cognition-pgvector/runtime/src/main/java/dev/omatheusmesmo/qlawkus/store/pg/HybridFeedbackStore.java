package dev.omatheusmesmo.qlawkus.store.pg;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.feedback.FeedbackQuery;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFeedbackStore;
import io.quarkus.logging.Log;

/**
 * Hybrid {@link FeedbackStore}, active when {@code qlawkus.cognition.backend=hybrid}. The files decide and the
 * {@code reply_feedback} table mirrors them. A mark the table did not take is still saved. A deletion starts at the
 * table and fails when the table does, so nothing the owner deleted stays there unnoticed.
 */
@ApplicationScoped
@Typed(HybridFeedbackStore.class)
public class HybridFeedbackStore implements FeedbackStore {

    private final MarkdownFeedbackStore files;
    private final ReplyFeedbackRepository mirror;
    private final PgWriteProbe writeProbe;

    @Inject
    public HybridFeedbackStore(AgentConfig config, ReplyFeedbackRepository mirror, PgWriteProbe writeProbe) {
        this.files = new MarkdownFeedbackStore(config);
        this.mirror = mirror;
        this.writeProbe = writeProbe;
    }

    @Override
    public Optional<ReplyFeedback> find(String turnId) {
        return files.find(turnId);
    }

    @Override
    public Map<String, ReplyFeedback> findAll(Collection<String> turnIds) {
        return files.findAll(turnIds);
    }

    @Override
    public List<ReplyFeedback> list(FeedbackQuery query) {
        return files.list(query);
    }

    @Override
    public List<ReplyFeedback> listAll() {
        return files.listAll();
    }

    @Override
    public void save(ReplyFeedback feedback) {
        files.save(feedback);
        try {
            mirror.save(feedback);
        } catch (RuntimeException e) {
            Log.warnf("The feedback on turn %s was saved in its file but not mirrored to the table (%s)",
                    feedback.turnId(), e.getClass().getSimpleName());
        }
    }

    @Override
    public boolean delete(String turnId) {
        boolean mirrored = mirror.delete(turnId);
        return files.delete(turnId) || mirrored;
    }

    @Override
    public void deleteByConversation(String conversationId) {
        mirror.deleteByConversation(conversationId);
        files.deleteByConversation(conversationId);
    }

    @Override
    public void purgeAll() {
        mirror.deleteAll();
        files.purgeAll();
    }

    @Override
    public void verifyWritable() {
        files.verifyWritable();
        writeProbe.verify(PgWriteProbe.Table.REPLY_FEEDBACK);
    }
}

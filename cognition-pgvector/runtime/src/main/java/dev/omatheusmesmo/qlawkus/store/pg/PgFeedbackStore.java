package dev.omatheusmesmo.qlawkus.store.pg;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Typed;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.feedback.FeedbackQuery;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;

@ApplicationScoped
@Typed(PgFeedbackStore.class)
public class PgFeedbackStore implements FeedbackStore {

    private final ReplyFeedbackRepository repository;
    private final PgWriteProbe writeProbe;

    @Inject
    public PgFeedbackStore(ReplyFeedbackRepository repository, PgWriteProbe writeProbe) {
        this.repository = repository;
        this.writeProbe = writeProbe;
    }

    @Override
    public Optional<ReplyFeedback> find(String turnId) {
        return repository.find(turnId);
    }

    @Override
    public Map<String, ReplyFeedback> findAll(Collection<String> turnIds) {
        return repository.findAll(turnIds);
    }

    @Override
    public List<ReplyFeedback> list(FeedbackQuery query) {
        return repository.list(query);
    }

    @Override
    public List<ReplyFeedback> listAll() {
        return repository.listAll();
    }

    @Override
    public void save(ReplyFeedback feedback) {
        repository.save(feedback);
    }

    @Override
    public boolean delete(String turnId) {
        return repository.delete(turnId);
    }

    @Override
    public void deleteByConversation(String conversationId) {
        repository.deleteByConversation(conversationId);
    }

    @Override
    public void purgeAll() {
        repository.deleteAll();
    }

    @Override
    public void verifyWritable() {
        writeProbe.verify(PgWriteProbe.Table.REPLY_FEEDBACK);
    }
}

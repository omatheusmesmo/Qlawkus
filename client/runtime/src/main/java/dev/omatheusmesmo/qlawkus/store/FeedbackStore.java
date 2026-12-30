package dev.omatheusmesmo.qlawkus.store;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.feedback.FeedbackQuery;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;

/**
 * Where the owner's marks on replies are kept, keyed by the turn. They are not part of the conversation: a stored message
 * is rewritten by the turn that is running and dropped by a compaction, and the mark has to survive both.
 */
public interface FeedbackStore {

    Optional<ReplyFeedback> find(String turnId);

    /** The marks of these turns by turn id, without an entry for a turn that has none. */
    Map<String, ReplyFeedback> findAll(Collection<String> turnIds);

    /** The marks the query asks for, the one changed last first. */
    List<ReplyFeedback> list(FeedbackQuery query);

    /** Every mark in the order of {@link #list}, in one read. */
    List<ReplyFeedback> listAll();

    /** Saves the mark in place of the one this turn had. */
    void save(ReplyFeedback feedback);

    /** Whether there was a mark to delete. */
    boolean delete(String turnId);

    void deleteByConversation(String conversationId);

    void purgeAll();

    /** Checks whether the backend can save marks without saving one. */
    void verifyWritable();
}

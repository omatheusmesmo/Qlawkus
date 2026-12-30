package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.TurnId;
import dev.omatheusmesmo.qlawkus.feedback.FeedbackQuery;
import dev.omatheusmesmo.qlawkus.feedback.Rating;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;

/** What every {@link FeedbackStore} backend promises, run against markdown, PostgreSQL and both together. */
abstract class FeedbackStoreContract {

    static final Instant AT = Instant.parse("2026-12-30T10:00:00.123Z");
    private static final FeedbackQuery ALL = new FeedbackQuery(null, null, 50);

    abstract FeedbackStore store();

    /** A store that has only what the one before it left behind. */
    abstract FeedbackStore afterARestart();

    static ReplyFeedback mark(String conversation, Rating rating, Instant changed) {
        return new ReplyFeedback(TurnId.next(), conversation, rating, null, List.of(), List.of(), AT, changed);
    }

    @Test
    void aMarkComesBackEqualAfterARestart() {
        ReplyFeedback full = new ReplyFeedback(TurnId.next(), "telegram:42", Rating.NOT_HELPFUL, "It moved, \"twice\"\nça va",
                List.of("id-1", "id-2"), List.of("find-the-room"), AT, AT.plusSeconds(5));
        store().save(full);

        assertEquals(Optional.of(full), afterARestart().find(full.turnId()));
        assertEquals(List.of(full), afterARestart().list(ALL));
    }

    @Test
    void theLastMarkOfATurnIsTheOneThatCounts() {
        ReplyFeedback first = mark("task-1", Rating.HELPFUL, AT);
        ReplyFeedback changed = new ReplyFeedback(first.turnId(), "task-1", Rating.NOT_HELPFUL, "On second thought",
                List.of(), List.of(), AT, AT.plusSeconds(9));
        store().save(first);
        store().save(changed);

        assertEquals(List.of(changed), store().list(ALL));
        assertEquals(List.of(), store().list(new FeedbackQuery(Rating.HELPFUL, null, 50)));
    }

    @Test
    void allMarksAreListedBeyondThePageOfTheApi() {
        List<ReplyFeedback> marks = IntStream.rangeClosed(1, FeedbackQuery.MAX_LIMIT + 1)
                .mapToObj(second -> mark("task-1", Rating.HELPFUL, AT.plusSeconds(second))).toList();
        marks.forEach(store()::save);

        assertEquals(marks.reversed(), store().listAll());
    }

    @Test
    void marksAreListedLastChangedFirstByRatingMomentAndNumber() {
        ReplyFeedback old = mark("task-1", Rating.HELPFUL, AT);
        ReplyFeedback middle = mark("task-1", Rating.NOT_HELPFUL, AT.plusSeconds(1));
        ReplyFeedback recent = mark("task-2", Rating.HELPFUL, AT.plusSeconds(2));
        List.of(middle, recent, old).forEach(store()::save);

        assertEquals(List.of(recent, middle, old), store().list(ALL));
        assertEquals(List.of(recent, old), store().list(new FeedbackQuery(Rating.HELPFUL, null, 50)));
        assertEquals(List.of(recent, middle), store().list(new FeedbackQuery(null, AT.plusSeconds(1), 50)));
        assertEquals(List.of(recent), store().list(new FeedbackQuery(null, null, 1)));
        assertEquals(Map.of(old.turnId(), old, recent.turnId(), recent),
                store().findAll(List.of(old.turnId(), TurnId.next(), recent.turnId())));
        assertEquals(Map.of(), store().findAll(List.of()));
    }

    @Test
    void aMarkIsDeletedAloneWithItsConversationOrWithEverything() {
        ReplyFeedback alone = mark("task-1", Rating.HELPFUL, AT);
        ReplyFeedback together = mark("task-1", Rating.HELPFUL, AT);
        ReplyFeedback elsewhere = mark("task-2", Rating.HELPFUL, AT);
        List.of(alone, together, elsewhere).forEach(store()::save);

        assertTrue(store().delete(alone.turnId()));
        assertFalse(store().delete(alone.turnId()));
        assertEquals(Optional.empty(), store().find(alone.turnId()));
        store().deleteByConversation("task-1");
        assertEquals(List.of(elsewhere), store().list(ALL));
        store().purgeAll();
        assertEquals(List.of(), afterARestart().list(ALL));
    }
}

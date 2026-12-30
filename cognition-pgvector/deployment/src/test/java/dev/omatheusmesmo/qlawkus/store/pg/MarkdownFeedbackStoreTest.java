package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.TurnId;
import dev.omatheusmesmo.qlawkus.feedback.FeedbackQuery;
import dev.omatheusmesmo.qlawkus.feedback.Rating;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownFeedbackStore;

class MarkdownFeedbackStoreTest extends FeedbackStoreContract {

    @TempDir
    Path root;

    @Override
    FeedbackStore store() {
        return new MarkdownFeedbackStore(directory());
    }

    @Override
    FeedbackStore afterARestart() {
        return store();
    }

    @Test
    void readingCreatesNothing() {
        assertEquals(Optional.empty(), store().find(TurnId.next()));
        assertEquals(List.of(), store().list(new FeedbackQuery(null, null, 50)));

        assertFalse(Files.exists(directory()));
    }

    @Test
    void aFileThatCannotBeReadHidesNoOtherMarkAndGoesWithAPurge() throws IOException {
        ReplyFeedback good = mark("task-1", Rating.HELPFUL, AT);
        String broken = TurnId.next();
        store().save(good);
        Files.writeString(directory().resolve(broken + ".json"), "{\"rating\": \"hel");

        assertEquals(List.of(good), store().list(new FeedbackQuery(null, null, 50)));
        assertEquals(Optional.empty(), store().find(broken));
        store().purgeAll();
        try (Stream<Path> left = Files.list(directory())) {
            assertEquals(0, left.count());
        }
    }

    @Test
    void anIdThatIsNotOfATurnNeverBecomesAPath() throws IOException {
        Path outside = Files.writeString(root.resolve("outside.json"), "{}");

        assertEquals(Optional.empty(), store().find("../outside"));
        assertFalse(store().delete("../outside"));
        assertFalse(Files.notExists(outside));
    }

    private Path directory() {
        return root.resolve(MarkdownFeedbackStore.DIRECTORY_NAME);
    }
}

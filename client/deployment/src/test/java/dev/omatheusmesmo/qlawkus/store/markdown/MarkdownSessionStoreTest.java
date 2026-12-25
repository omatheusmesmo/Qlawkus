package dev.omatheusmesmo.qlawkus.store.markdown;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.session.Lifetime;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;

class MarkdownSessionStoreTest {

    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    @TempDir
    Path root;

    private static Session task(String id, SessionStatus status, Instant at, SessionBinding... bindings) {
        return new Session(id, SessionKind.TASK, status, Lifetime.PERSISTENT, null, "title " + id, null, null, AT,
                at, at, null, null, List.of(bindings));
    }

    @Test
    void aSavedSessionIsFoundAgainByANewStoreOverTheSameDirectory() {
        Path dir = root.resolve("sessions");
        Session session = task("task-1", SessionStatus.ACTIVE, AT);
        new MarkdownSessionStore(dir).save(session);

        assertEquals(Optional.of(session), new MarkdownSessionStore(dir).findRecorded("task-1"));
    }

    @Test
    void listFiltersByStatusAndPutsTheMostRecentlyActiveFirst() {
        MarkdownSessionStore store = new MarkdownSessionStore(root.resolve("sessions"));
        Session old = task("a-old", SessionStatus.ACTIVE, AT);
        Session recent = task("b-recent", SessionStatus.ACTIVE, AT.plusSeconds(60));
        Session suspended = task("c-suspended", SessionStatus.SUSPENDED, AT.plusSeconds(30));
        Session closed = task("d-closed", SessionStatus.CLOSED, AT.plusSeconds(90));
        List.of(old, recent, suspended, closed).forEach(store::save);

        assertEquals(List.of(closed, recent, suspended, old), store.list());
        assertEquals(List.of(recent, old), store.list(SessionStatus.ACTIVE));
        assertEquals(List.of(recent, suspended, old), store.list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED));
    }

    @Test
    void findByBindingMatchesTheExactChatAndThreadAndNullMatchesOnlyNull() {
        MarkdownSessionStore store = new MarkdownSessionStore(root.resolve("sessions"));
        Session wholeChat = task("whole", SessionStatus.ACTIVE, AT, new SessionBinding("discord", "42", null));
        Session thread = task("thread", SessionStatus.ACTIVE, AT, new SessionBinding("discord", "42", "7"));
        store.save(wholeChat);
        store.save(thread);

        assertEquals(Optional.of(wholeChat), store.findByBinding("discord", "42", null));
        assertEquals(Optional.of(thread), store.findByBinding("discord", "42", "7"));
        assertEquals(Optional.empty(), store.findByBinding("discord", "42", "8"));
        assertEquals(Optional.empty(), store.findByBinding("telegram", "42", null));
    }

    @Test
    void aClosedSessionIsNeverFoundByItsBinding() {
        MarkdownSessionStore store = new MarkdownSessionStore(root.resolve("sessions"));
        store.save(task("gone", SessionStatus.CLOSED, AT, new SessionBinding("discord", "42", null)));

        assertEquals(Optional.empty(), store.findByBinding("discord", "42", null));
    }

    @Test
    void savingAgainOverwritesTheOneFileAndAnOlderCopyDoesNotReplaceANewerOne() throws Exception {
        Path dir = root.resolve("sessions");
        MarkdownSessionStore store = new MarkdownSessionStore(dir);
        Session newer = task("task-1", SessionStatus.CLOSED, AT.plusSeconds(60));
        store.save(task("task-1", SessionStatus.ACTIVE, AT));
        store.save(newer);
        store.save(task("task-1", SessionStatus.ACTIVE, AT));

        assertEquals(Optional.of(newer), store.findRecorded("task-1"));
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(List.of("task-1.json"), files.map(file -> file.getFileName().toString()).toList());
        }
    }

    @Test
    void concurrentSavesThroughSeparateStoresNeverLeaveATruncatedFile() throws Exception {
        Path dir = root.resolve("sessions");
        int writers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> running = new ArrayList<>();
        for (int i = 0; i < writers; i++) {
            Instant at = AT.plusSeconds(i);
            running.add(pool.submit(() -> {
                MarkdownSessionStore own = new MarkdownSessionStore(dir);
                start.await();
                for (int round = 0; round < 25; round++) {
                    own.save(task("shared", SessionStatus.ACTIVE, at.plusMillis(round)));
                }
                return null;
            }));
        }
        start.countDown();
        for (var run : running) {
            run.get();
        }
        pool.shutdown();

        assertTrue(new MarkdownSessionStore(dir).findRecorded("shared").isPresent());
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(List.of("shared.json"), files.map(file -> file.getFileName().toString()).toList());
        }
    }

    @Test
    void anUnreadableOrMismatchedFileIsSkippedAndTheOthersStillLoad() throws Exception {
        Path dir = root.resolve("sessions");
        MarkdownSessionStore store = new MarkdownSessionStore(dir);
        Session good = task("good", SessionStatus.ACTIVE, AT);
        store.save(good);
        Files.writeString(dir.resolve("broken.json"), "{not json", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("liar.json"), SessionJson.write(task("other", SessionStatus.ACTIVE, AT)),
                StandardCharsets.UTF_8);

        assertEquals(List.of(good), store.list());
        assertEquals(Optional.empty(), store.findRecorded("broken"));
        assertEquals(Optional.empty(), store.findRecorded("liar"));
    }

    @Test
    void anIdThatCouldLeaveTheDirectoryIsRefusedOnSaveAndFindsNothing() throws Exception {
        Path dir = root.resolve("sessions");
        MarkdownSessionStore store = new MarkdownSessionStore(dir);
        Files.createDirectories(root.resolve("secret"));
        Files.writeString(root.resolve("secret.json"), SessionJson.write(task("x", SessionStatus.ACTIVE, AT)));

        assertThrows(IllegalArgumentException.class, () -> store.save(task("../escape", SessionStatus.ACTIVE, AT)));
        assertThrows(IllegalArgumentException.class, () -> store.save(task("", SessionStatus.ACTIVE, AT)));
        assertEquals(Optional.empty(), store.findRecorded("../secret"));
        assertEquals(Optional.empty(), store.findRecorded(""));
        assertEquals(Optional.empty(), store.findRecorded(null));
        try (Stream<Path> files = Files.walk(root)) {
            assertFalse(files.anyMatch(file -> file.getFileName().toString().equals("escape.json")));
        }
    }

    @Test
    void listNeverDropsTheMostRecentSessionWhenManyOlderOnesSortBeforeIt() throws Exception {
        Path dir = root.resolve("sessions");
        Files.createDirectories(dir);
        for (int i = 0; i < 10_050; i++) {
            Session old = task(String.format("a-%05d", i), SessionStatus.CLOSED, AT);
            Files.writeString(dir.resolve(old.id() + ".json"), SessionJson.write(old), StandardCharsets.UTF_8);
        }
        Session recent = task("z-recent", SessionStatus.ACTIVE, AT.plusSeconds(60));
        MarkdownSessionStore store = new MarkdownSessionStore(dir);
        store.save(recent);

        assertEquals(List.of(recent), store.list(SessionStatus.ACTIVE));
        assertEquals(10_051, store.list().size());
    }

    @Test
    void verifyWritableLeavesNoSessionBehind() {
        MarkdownSessionStore store = new MarkdownSessionStore(root.resolve("sessions"));
        store.verifyWritable();

        assertTrue(store.list().isEmpty());
    }

    @Test
    void anAbsentDirectoryReadsAsEmptyWithoutBeingCreated() {
        Path dir = root.resolve("sessions");
        MarkdownSessionStore store = new MarkdownSessionStore(dir);

        assertTrue(store.list().isEmpty());
        assertEquals(Optional.empty(), store.findRecorded("any"));
        assertFalse(Files.exists(dir));
    }
}

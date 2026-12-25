package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.sql.DataSource;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSessionStore;
import io.quarkus.arc.ClientProxy;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class PgSessionStoreTest extends SessionStoreContract {

    @TempDir
    Path directory;

    @Inject
    SessionStore store;

    @Inject
    DataSource dataSource;

    @Inject
    SessionRepository repository;

    @Inject
    PgWriteProbe probe;

    @BeforeEach
    @AfterEach
    void emptyTables() throws Exception {
        try (var connection = dataSource.getConnection();
                var statement = connection.prepareStatement("DELETE FROM session")) {
            statement.executeUpdate();
        }
    }

    @Override
    SessionStore store() {
        return store;
    }

    @Test
    void manyCallersRecordingTheSameNewSessionAtOnceAllSucceedAndTheNewestCopyWins() throws Exception {
        int callers = 12;
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> saves = new ArrayList<>();
            for (int i = 0; i < callers; i++) {
                Session copy = task("raced", SessionStatus.ACTIVE, AT.plusSeconds(i));
                saves.add(pool.submit(() -> {
                    start.await();
                    store.save(copy);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> save : saves) {
                save.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(AT.plusSeconds(callers - 1), store.findRecorded("raced").orElseThrow().updatedAt());
    }

    @Test
    void theConfiguredBackendIsPostgreSQL() {
        assertInstanceOf(PgSessionStore.class, ClientProxy.unwrap(store));
    }

    @Test
    void switchingFromMarkdownKeepsTheSessionsTheFilesHold() {
        Session recorded = task("from-files", SessionStatus.ACTIVE, AT);
        markdown().save(recorded);
        Session newer = task("both", SessionStatus.CLOSED, AT.plusSeconds(60));
        markdown().save(task("both", SessionStatus.ACTIVE, AT));
        store.save(newer);
        var afterSwitch = new PgSessionStore(config(), repository, probe);

        assertEquals(Optional.of(recorded), afterSwitch.findRecorded("from-files"));
        assertEquals(Optional.of(newer), afterSwitch.findRecorded("both"));
        assertEquals(List.of(newer, recorded), afterSwitch.list());
        assertEquals(Optional.of(recorded), markdown().findRecorded("from-files"));
        assertEquals(SessionStatus.ACTIVE, markdown().findRecorded("both").orElseThrow().status());
    }

    @Test
    void aSessionFileNeverShadowsANewerRow() {
        markdown().save(task("task-1", SessionStatus.ACTIVE, AT));
        store.save(task("task-1", SessionStatus.CLOSED, AT.plusSeconds(60)));

        assertEquals(SessionStatus.CLOSED, new PgSessionStore(config(), repository, probe).findRecorded("task-1")
                .orElseThrow().status());
    }

    @Test
    void verifyWritableChecksBothTables() {
        var recording = new RecordingWriteProbe();
        new PgSessionStore(config(), repository, recording).verifyWritable();

        assertEquals(List.of(PgWriteProbe.Table.SESSION, PgWriteProbe.Table.SESSION_BINDING), recording.probed);
        assertTrue(store.list().isEmpty());
    }

    private AgentConfig config() {
        AgentConfig config = mock(AgentConfig.class, RETURNS_DEEP_STUBS);
        when(config.state().root()).thenReturn(directory.toString());
        return config;
    }

    private MarkdownSessionStore markdown() {
        return new MarkdownSessionStore(directory.resolve(MarkdownSessionStore.DIRECTORY_NAME));
    }
}

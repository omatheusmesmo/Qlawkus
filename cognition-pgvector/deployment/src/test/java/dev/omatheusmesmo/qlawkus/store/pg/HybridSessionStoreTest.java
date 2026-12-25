package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import javax.sql.DataSource;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionBinding;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.markdown.MarkdownSessionStore;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class HybridSessionStoreTest extends SessionStoreContract {

    @TempDir
    Path directory;

    @Inject
    DataSource dataSource;

    @Inject
    SessionRepository repository;

    @Inject
    PgWriteProbe probe;

    private HybridSessionStore hybrid;

    @BeforeEach
    @AfterEach
    void emptyTables() throws Exception {
        try (var connection = dataSource.getConnection();
                var statement = connection.prepareStatement("DELETE FROM session")) {
            statement.executeUpdate();
        }
        hybrid = new HybridSessionStore(config(), repository, probe);
    }

    @Override
    SessionStore store() {
        return hybrid;
    }

    @Test
    void aCloseInTheFilesBeatsAStaleActiveCopyInPostgreSQLAndRepairsIt() {
        Session active = task("task-1", SessionStatus.ACTIVE, AT, new SessionBinding("discord", "42", null));
        Session closed = task("task-1", SessionStatus.CLOSED, AT.plusSeconds(60), new SessionBinding("discord", "42", null));
        repository.save(active, true);
        markdown().save(closed);

        assertEquals(Optional.of(closed), hybrid.findRecorded("task-1"));
        assertEquals(Optional.empty(), hybrid.findByBinding("discord", "42", null));
        assertEquals(Optional.of(closed), repository.find("task-1"));
    }

    @Test
    void aNewerRowRepairsAStaleFile() {
        Session stale = task("task-1", SessionStatus.ACTIVE, AT);
        Session newer = task("task-1", SessionStatus.SUSPENDED, AT.plusSeconds(60));
        markdown().save(stale);
        repository.save(newer, true);

        assertEquals(Optional.of(newer), hybrid.findRecorded("task-1"));
        assertEquals(Optional.of(newer), markdown().findRecorded("task-1"));
    }

    @Test
    void aSessionOnlyOneSideHoldsIsListedAndCopiedToTheOther() {
        Session fileOnly = task("file-only", SessionStatus.ACTIVE, AT);
        Session rowOnly = task("row-only", SessionStatus.ACTIVE, AT.plusSeconds(1));
        markdown().save(fileOnly);
        repository.save(rowOnly, true);

        assertEquals(List.of(rowOnly, fileOnly), hybrid.list());
        assertEquals(Optional.of(rowOnly), markdown().findRecorded("row-only"));
        assertEquals(Optional.of(fileOnly), repository.find("file-only"));
    }

    @Test
    void aSaveLandsInBothAndAFilesystemFailureStillReachesPostgreSQL() throws Exception {
        Session session = task("task-1", SessionStatus.ACTIVE, AT);
        hybrid.save(session);

        assertEquals(Optional.of(session), markdown().findRecorded("task-1"));
        assertEquals(Optional.of(session), repository.find("task-1"));

        Path blocked = directory.resolve("blocked");
        Files.createDirectories(blocked);
        Files.createFile(blocked.resolve(MarkdownSessionStore.DIRECTORY_NAME));
        AgentConfig broken = mock(AgentConfig.class, RETURNS_DEEP_STUBS);
        when(broken.state().root()).thenReturn(blocked.toString());
        var failing = new HybridSessionStore(broken, repository, probe);
        Session other = task("other", SessionStatus.ACTIVE, AT);

        assertThrows(RuntimeException.class, () -> failing.save(other));
        assertEquals(Optional.of(other), repository.find("other"));
    }

    @Test
    void verifyWritableProbesTheFilesAndBothTables() {
        var recording = new RecordingWriteProbe();
        new HybridSessionStore(config(), repository, recording).verifyWritable();

        assertEquals(List.of(PgWriteProbe.Table.SESSION, PgWriteProbe.Table.SESSION_BINDING), recording.probed);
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

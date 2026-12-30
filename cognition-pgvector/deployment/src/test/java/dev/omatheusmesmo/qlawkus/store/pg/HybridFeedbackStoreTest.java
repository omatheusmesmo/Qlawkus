package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.util.Optional;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.feedback.Rating;
import dev.omatheusmesmo.qlawkus.feedback.ReplyFeedback;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class HybridFeedbackStoreTest extends FeedbackStoreContract {

    @TempDir
    Path directory;

    @Inject
    ReplyFeedbackRepository repository;

    @Inject
    PgWriteProbe probe;

    @BeforeEach
    @AfterEach
    void emptyTable() {
        repository.deleteAll();
    }

    @Override
    FeedbackStore store() {
        return new HybridFeedbackStore(config(), repository, probe);
    }

    @Override
    FeedbackStore afterARestart() {
        return store();
    }

    @Test
    void theTableHoldsWhatTheFilesDoAndLosesItWithThem() {
        ReplyFeedback mark = mark("task-1", Rating.HELPFUL, AT);

        store().save(mark);
        assertEquals(Optional.of(mark), repository.find(mark.turnId()));
        store().delete(mark.turnId());
        assertEquals(Optional.empty(), repository.find(mark.turnId()));
    }

    @Test
    void withoutTheDatabaseAMarkIsSavedButADeletionFails() {
        ReplyFeedbackRepository down = mock(ReplyFeedbackRepository.class);
        doThrow(new IllegalStateException("database is down")).when(down).save(any());
        when(down.delete(any())).thenThrow(new IllegalStateException("database is down"));
        FeedbackStore store = new HybridFeedbackStore(config(), down, probe);
        ReplyFeedback mark = mark("task-1", Rating.HELPFUL, AT);

        store.save(mark);

        assertEquals(Optional.of(mark), store.find(mark.turnId()));
        assertThrows(IllegalStateException.class, () -> store.delete(mark.turnId()));
        assertEquals(Optional.of(mark), store.find(mark.turnId()));
    }

    private AgentConfig config() {
        AgentConfig config = mock(AgentConfig.class, RETURNS_DEEP_STUBS);
        when(config.state().root()).thenReturn(directory.toString());
        return config;
    }
}

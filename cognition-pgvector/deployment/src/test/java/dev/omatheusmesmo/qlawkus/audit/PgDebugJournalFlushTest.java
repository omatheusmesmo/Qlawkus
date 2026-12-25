package dev.omatheusmesmo.qlawkus.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.enterprise.inject.Instance;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.store.pg.CognitionBackendState;
import io.agroal.api.AgroalDataSource;
import tools.jackson.databind.json.JsonMapper;

/** Pins that the journal asks for a flush only while it holds something to write. */
class PgDebugJournalFlushTest {

    private final Deque<Runnable> timers = new ArrayDeque<>();
    private final AtomicInteger rows = new AtomicInteger();
    private final ScheduledExecutorService executor = mock(ScheduledExecutorService.class);
    private PgDebugJournal journal;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void journalOnPostgres() throws SQLException {
        when(executor.schedule(any(Runnable.class), anyLong(), any())).thenAnswer(call -> {
            timers.add(call.getArgument(0));
            return null;
        });
        PreparedStatement insert = mock(PreparedStatement.class);
        Connection connection = mock(Connection.class);
        when(connection.prepareStatement(any())).thenReturn(insert);
        AgroalDataSource dataSource = mock(AgroalDataSource.class);
        when(dataSource.getConnection()).thenReturn(connection);
        Instance<AgroalDataSource> dataSources = mock(Instance.class);
        when(dataSources.get()).thenReturn(dataSource);
        doAnswer(call -> rows.incrementAndGet()).when(insert).addBatch();
        DebugHistoryConfig config = mock(DebugHistoryConfig.class);
        when(config.enabled()).thenReturn(true);
        CognitionBackendState backend = mock(CognitionBackendState.class);
        when(backend.usesPostgres()).thenReturn(true);
        journal = new PgDebugJournal(dataSources, JsonMapper.builder().build(), config, backend, executor);
    }

    @Test
    void aBurstIsWrittenByOneTimerAndNoneIsLeftWhenTheQueueIsEmpty() {
        journal.enqueue(entry());
        journal.enqueue(entry());
        assertEquals(1, timers.size());

        timers.remove().run();

        assertEquals(2, rows.get());
        assertEquals(0, timers.size());

        journal.enqueue(entry());
        assertEquals(1, timers.size());
    }

    @Test
    void whatDoesNotFitInOneBatchIsWrittenByTheNextTimer() {
        for (int i = 0; i < 300; i++) {
            journal.enqueue(entry());
        }

        timers.remove().run();
        assertEquals(256, rows.get());
        assertEquals(1, timers.size());

        timers.remove().run();
        assertEquals(300, rows.get());
        assertEquals(0, timers.size());
    }

    @Test
    void aTimerRefusedAtShutdownNeitherFailsTheCallerNorBlocksALaterFlush() {
        when(executor.schedule(any(Runnable.class), anyLong(), any())).thenThrow(new RejectedExecutionException())
                .thenAnswer(call -> {
                    timers.add(call.getArgument(0));
                    return null;
                });

        journal.enqueue(entry());
        journal.enqueue(entry());
        timers.remove().run();

        assertEquals(2, rows.get());
    }

    private static DebugEntry entry() {
        return new DebugEntry(0, Instant.EPOCH, "tool", UUID.randomUUID(), null, null, null, null, "fixture", null,
                "ok", JsonMapper.builder().build().createObjectNode(), null);
    }
}

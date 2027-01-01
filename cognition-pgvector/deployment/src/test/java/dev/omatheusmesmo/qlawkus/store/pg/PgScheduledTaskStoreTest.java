package dev.omatheusmesmo.qlawkus.store.pg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

import jakarta.inject.Inject;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.task.ScheduledTask;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import dev.omatheusmesmo.qlawkus.task.TaskRuns;
import dev.omatheusmesmo.qlawkus.task.TaskStatus;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class PgScheduledTaskStoreTest {

    private static final String RECURRING = "0 0 9 * * ? 2099";

    @Inject
    ScheduledTaskStore store;

    @Inject
    ScheduledTaskRepository repository;

    @Inject
    DataSource dataSource;

    @BeforeEach
    @AfterEach
    void emptyTable() {
        repository.deleteAll();
    }

    @Test
    void aTaskScheduledFromAThreadKeepsItsThread() {
        ScheduledTask task = new ScheduledTask(DynamicTaskScheduler.ID_PREFIX + UUID.randomUUID(), "discord:42",
                new TaskDestination("discord", "42", "777"), "stand up", RECURRING, false,
                Instant.parse("2026-11-01T10:00:00Z"), TaskStatus.ACTIVE);

        store.save(task);

        assertEquals(List.of(task), store.loadAll());
    }

    @Test
    void aSavedTaskIsLoadedWithEveryField() {
        ScheduledTask task = task(RECURRING, TaskStatus.ACTIVE);

        store.save(task);

        assertEquals(List.of(task), store.loadAll());
    }

    @Test
    void aTemplateBackedTaskIsSavedWithNullPromptAndValuesMap() {
        ScheduledTask templateTask = new ScheduledTask(DynamicTaskScheduler.ID_PREFIX + UUID.randomUUID(),
                "telegram:42", new TaskDestination("telegram", "42"), null, RECURRING, false,
                Instant.parse("2026-11-01T10:00:00Z"), TaskStatus.ACTIVE,
                "daily-audit", Map.of("repo", "acme/app"));

        store.save(templateTask);

        assertEquals(List.of(templateTask), store.loadAll());
    }

    @Test
    void aPausedTaskKeepsItsCountsAndAStatusThatAnOlderReleaseCanRead() throws Exception {
        ScheduledTask paused = task(RECURRING, TaskStatus.PAUSED).withRuns(new TaskRuns(LocalDate.parse("2027-01-31"), 7, 3));

        store.save(paused);

        assertEquals(List.of(paused), store.loadAll());
        try (var connection = dataSource.getConnection();
                var rows = connection.createStatement().executeQuery("SELECT status FROM scheduled_task")) {
            assertTrue(rows.next());
            assertEquals("ACTIVE", rows.getString(1));
        }
    }

    @Test
    void savingAgainUpdatesTheStatusOfTheSameRecord() {
        ScheduledTask active = task(RECURRING, TaskStatus.ACTIVE);
        store.save(active);

        store.save(withStatus(active, TaskStatus.MISSED));

        List<ScheduledTask> loaded = store.loadAll();
        assertEquals(1, loaded.size());
        assertEquals(TaskStatus.MISSED, loaded.get(0).status());
    }

    @Test
    void deleteRemovesTheRecord() {
        ScheduledTask task = task(RECURRING, TaskStatus.ACTIVE);
        store.save(task);

        store.delete(task.id());

        assertTrue(store.loadAll().isEmpty());
    }

    @Test
    void theWriteProbeAcceptsTheTableTheStoreWrites() {
        store.verifyWritable();
    }

    private static ScheduledTask task(String cron, TaskStatus status) {
        return new ScheduledTask(DynamicTaskScheduler.ID_PREFIX + UUID.randomUUID(), "telegram:42",
                new TaskDestination("telegram", "42"), "stand up", cron, DynamicTaskScheduler.isOneShot(cron),
                Instant.parse("2026-11-01T10:00:00Z"), status);
    }

    private static ScheduledTask withStatus(ScheduledTask task, TaskStatus status) {
        return new ScheduledTask(task.id(), task.memoryId(), task.destination(), task.task(), task.cron(),
                task.oneShot(), task.createdAt(), status);
    }
}

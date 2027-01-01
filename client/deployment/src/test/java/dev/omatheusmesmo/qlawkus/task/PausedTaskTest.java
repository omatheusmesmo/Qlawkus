package dev.omatheusmesmo.qlawkus.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.enterprise.event.Event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.task.TaskAuditEvent.Stage;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.scheduler.Trigger;

class PausedTaskTest {

    private static final TaskDestination CHAT = new TaskDestination("telegram", "42");

    private final AtomicBoolean paused = new AtomicBoolean(true);
    private final Scheduler scheduler = mock(Scheduler.class);
    private final AgentRunner agent = mock(AgentRunner.class);
    private final ScheduledTaskStore store = mock(ScheduledTaskStore.class);
    private final TaskAudit audit = mock(TaskAudit.class);
    private DynamicTaskScheduler tasks;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        Scheduler.JobDefinition<?> definition = mock(Scheduler.JobDefinition.class, RETURNS_SELF);
        Trigger trigger = mock(Trigger.class);
        when(trigger.getNextFireTime()).thenReturn(Instant.now().plusSeconds(60));
        doReturn(definition).when(scheduler).newJob(anyString());
        when(definition.schedule()).thenReturn(trigger);
        AgentConfig config = mock(AgentConfig.class);
        when(config.timezone()).thenReturn("America/Sao_Paulo");
        tasks = new DynamicTaskScheduler(scheduler, agent, mock(ConversationLifecycle.class), new AgentDeliveryContext(),
                mock(Event.class), mock(Event.class), config, store, audit, ActivityLog.NOOP, null,
                new ConversationTurnGate(), paused::get, null);
    }

    @Test
    void aRecurringTaskWaitsForItsNextTimeAndStaysScheduled() {
        String id = tasks.create("telegram:42", CHAT, "stand up", "0 0 9 * * ?").task().id();

        tasks.fire(id);

        verify(agent, never()).chat(any(), any());
        verify(scheduler, never()).unscheduleJob(id);
        assertEquals(TaskStatus.ACTIVE, tasks.list().getFirst().task().status());
    }

    @Test
    void aOneTimeTaskIsMissedAndKeptInsteadOfRunningLate() {
        String id = tasks.create("telegram:42", CHAT, "call home", "0 0 9 1 1 ? 2099").task().id();

        tasks.fire(id);
        paused.set(false);
        tasks.fire(id);

        verify(agent, never()).chat(any(), any());
        verify(scheduler).unscheduleJob(id);
        verify(store, never()).delete(id);
        verify(store).save(argThat(task -> task.id().equals(id) && task.status() == TaskStatus.MISSED));
        verify(audit).record(argThat(event -> event.stage() == Stage.MISSED));
        assertEquals(TaskStatus.MISSED, tasks.list().getFirst().task().status());
    }
}

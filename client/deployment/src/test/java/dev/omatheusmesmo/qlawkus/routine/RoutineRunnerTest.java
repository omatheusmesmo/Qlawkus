package dev.omatheusmesmo.qlawkus.routine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import org.awaitility.Awaitility;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyPause;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

@QuarkusTest
@TestProfile(RoutineRunnerTest.Enabled.class)
class RoutineRunnerTest {

    public static class Enabled implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.routines.weekly.enabled", "true", "qlawkus.routines.morning.enabled", "true",
                    "qlawkus.routines.morning.abandoned-after-days", "9");
        }
    }

    private static final OwnerChat TELEGRAM = new OwnerChat("telegram", "42", Instant.EPOCH);

    @Inject
    RoutineRunner routines;

    @Inject
    AgentDeliveryContext delivery;

    @Inject
    AutonomyPause pause;

    @InjectMock
    AgentRunner agent;

    @InjectMock
    OwnerChatDirectory owners;

    @InjectMock
    ConversationLifecycle lifecycle;

    private int expectedDeliveries;

    @BeforeEach
    void reset() {
        expectedDeliveries = 0;
        Delivered.ALL.clear();
        delivery.clear();
        when(owners.mostRecent()).thenReturn(Optional.of(TELEGRAM));
    }

    /**
     * Every run with a destination sends its notice asynchronously. A test that does not wait for it
     * would let it land in the next test's list, so each test drains its own before it ends.
     */
    @AfterEach
    void drain() {
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> Delivered.ALL.size() >= expectedDeliveries);
    }

    private RoutineOutcome run(Routine routine) {
        RoutineOutcome outcome = routines.runScheduled(routine);
        if (outcome != RoutineOutcome.NO_DESTINATION) {
            expectedDeliveries++;
        }
        return outcome;
    }

    @Test
    void theWeeklyReportGoesToTheOwnersMostRecentChat() {
        when(agent.chat(anyString(), anyString())).thenReturn("Shipped three PRs.");

        assertEquals(RoutineOutcome.SENT, run(Routine.WEEKLY));

        awaitDelivery();
        assertEquals(List.of("telegram|42|Shipped three PRs."), Delivered.ALL);
    }

    @Test
    void aPauseHoldsTheScheduledRunAndNotTheOneTheOwnerAsksFor() {
        when(agent.chat(anyString(), anyString())).thenReturn("Shipped three PRs.");
        pause.pause();
        try {
            assertEquals(RoutineOutcome.PAUSED, routines.runScheduled(Routine.WEEKLY));
            verify(agent, never()).chat(anyString(), anyString());

            expectedDeliveries++;
            assertEquals(RoutineOutcome.SENT, routines.runNow(Routine.WEEKLY));
        } finally {
            pause.resume();
        }
    }

    @Test
    void aRoutineAppliesTheBackgroundIdleRuleBeforeItsTurn() {
        when(agent.chat(anyString(), anyString())).thenReturn("ok");

        run(Routine.MORNING);

        ArgumentCaptor<String> memoryId = ArgumentCaptor.forClass(String.class);
        verify(agent).chat(memoryId.capture(), anyString());
        InOrder order = Mockito.inOrder(lifecycle, agent);
        order.verify(lifecycle).beforeBackgroundTurn(memoryId.getValue());
        order.verify(agent).chat(eq(memoryId.getValue()), anyString());
    }

    @Test
    void theModelIsAskedForTheRoutinesOwnPrompt() {
        when(agent.chat(anyString(), anyString())).thenReturn("ok");

        run(Routine.MORNING);

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(agent).chat(anyString(), prompt.capture());
        assertTrue(prompt.getValue().contains("Google Calendar"), prompt.getValue());
        assertTrue(prompt.getValue().contains("9 days"), "the configured threshold reaches the prompt");
    }

    @Test
    void theRunIsOnTheBatchWorkloadWithTheDestinationBoundAndClearedAfter() {
        AtomicReference<String> workload = new AtomicReference<>();
        AtomicReference<String> chat = new AtomicReference<>();
        AtomicReference<Boolean> unattended = new AtomicReference<>();
        when(agent.chat(anyString(), anyString())).thenAnswer(invocation -> {
            workload.set(WorkloadContext.current());
            chat.set(delivery.providerId() + ":" + delivery.chatId());
            unattended.set(delivery.unattended());
            return "report";
        });

        run(Routine.WEEKLY);

        assertEquals(WorkloadContext.BATCH, workload.get(), "nobody is waiting on a routine");
        assertEquals("telegram:42", chat.get(), "the tools of the turn can see where the answer goes");
        assertEquals(Boolean.TRUE, unattended.get(), "a routine run is marked unattended");
        assertNull(delivery.chatId(), "the thread is left clean");
        assertFalse(delivery.unattended(), "unattended is cleared after the routine");
    }

    @Test
    void withNoKnownChatTheAgentIsNotEvenAsked() {
        when(owners.mostRecent()).thenReturn(Optional.empty());

        assertEquals(RoutineOutcome.NO_DESTINATION, run(Routine.WEEKLY));

        verify(agent, never()).chat(anyString(), anyString());
    }

    @Test
    void aFailedRunTellsTheOwnerWithoutLeakingTheErrorMessage() {
        when(agent.chat(anyString(), anyString())).thenThrow(new IllegalStateException("token sk-secret rejected"));

        assertEquals(RoutineOutcome.FAILED, run(Routine.WEEKLY));

        awaitDelivery();
        String notice = Delivered.ALL.getFirst();
        assertTrue(notice.startsWith("telegram|42|"), notice);
        assertTrue(notice.contains("weekly report"), notice);
        assertTrue(notice.contains("IllegalStateException"), notice);
        assertFalse(notice.contains("sk-secret"), notice);
    }

    @Test
    void aBlankReplyIsReportedInsteadOfDroppedSilently() {
        when(agent.chat(anyString(), anyString())).thenReturn("  ");

        assertEquals(RoutineOutcome.NO_REPORT, run(Routine.MORNING));

        awaitDelivery();
        assertTrue(Delivered.ALL.getFirst().contains("Monday briefing"), Delivered.ALL.getFirst());
    }

    @Test
    void aFailedRunIsNotRetried() {
        when(agent.chat(anyString(), anyString())).thenThrow(new IllegalStateException("down"));

        run(Routine.WEEKLY);

        verify(agent, times(1)).chat(anyString(), anyString());
    }

    private void awaitDelivery() {
        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> Delivered.ALL.size() >= expectedDeliveries);
    }

    @ApplicationScoped
    static class Delivered {

        static final List<String> ALL = new CopyOnWriteArrayList<>();

        void on(@ObservesAsync WorkflowResultReadyEvent event) {
            ALL.add(event.providerId() + "|" + event.chatId() + "|" + event.response());
        }
    }
}

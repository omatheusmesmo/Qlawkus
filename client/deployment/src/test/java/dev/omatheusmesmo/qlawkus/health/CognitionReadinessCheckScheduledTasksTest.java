package dev.omatheusmesmo.qlawkus.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.util.Map;

import org.eclipse.microprofile.health.HealthCheckResponse;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.approval.ApprovalStore;
import dev.omatheusmesmo.qlawkus.cognition.JournalDays;
import dev.omatheusmesmo.qlawkus.config.SkillsConfig;
import dev.omatheusmesmo.qlawkus.skill.SkillStore;
import dev.omatheusmesmo.qlawkus.store.DurableTaskStateStore;
import dev.omatheusmesmo.qlawkus.store.EpisodicStore;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.FeedbackStore;
import dev.omatheusmesmo.qlawkus.store.OwnerChatStore;
import dev.omatheusmesmo.qlawkus.store.ScheduledTaskStore;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import dev.omatheusmesmo.qlawkus.store.SoulStore;
import dev.omatheusmesmo.qlawkus.store.UserProfileStore;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;

/**
 * Pins how readiness treats the agent-created task store: its write probe is part of the
 * learning stores, so a failing one is named under {@code degraded} and leaves the instance UP. Only
 * the turn path blocks readiness, and the task store is not on it.
 */
class CognitionReadinessCheckScheduledTasksTest {

    private final ScheduledTaskStore scheduledTaskStore = mock(ScheduledTaskStore.class);
    private final OwnerChatStore ownerChatStore = mock(OwnerChatStore.class);
    private final SessionStore sessionStore = mock(SessionStore.class);
    private final ApprovalStore approvalStore = mock(ApprovalStore.class);
    private final CognitionReadinessCheck check = new CognitionReadinessCheck(mock(SoulStore.class),
            mock(UserProfileStore.class), mock(SkillStore.class), mock(WorkingMemoryStore.class), mock(FactStore.class),
            mock(EpisodicStore.class), scheduledTaskStore, ownerChatStore, sessionStore, mock(DurableTaskStateStore.class),
            mock(FeedbackStore.class), mock(SkillsConfig.class), approvalStore, mock(JournalDays.class));

    @Test
    void aTaskStoreThatCannotWriteIsDegradedAndTheInstanceStaysUp() {
        doThrow(new IllegalStateException("read-only file system")).when(scheduledTaskStore).verifyWritable();

        HealthCheckResponse response = check.call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals("scheduledTasks", response.getData().orElseThrow().get("degraded"));
    }

    @Test
    void aWritableTaskStoreLeavesReadinessWithoutADegradedStore() {

        HealthCheckResponse response = check.call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertFalse(response.getData().orElse(Map.of()).containsKey("degraded"));
        verify(scheduledTaskStore).verifyWritable();
        verify(ownerChatStore).verifyWritable();
    }

    @Test
    void anOwnerChatStoreThatCannotWriteIsDegradedAndTheInstanceStaysUp() {
        doThrow(new IllegalStateException("read-only file system")).when(ownerChatStore).verifyWritable();

        HealthCheckResponse response = check.call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals("ownerChats", response.getData().orElseThrow().get("degraded"));
    }

    @Test
    void anApprovalStoreThatCannotWriteIsDegradedAndTheInstanceStaysUp() {
        doThrow(new IllegalStateException("read-only file system")).when(approvalStore).verifyWritable();

        HealthCheckResponse response = check.call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals("approvals", response.getData().orElseThrow().get("degraded"));
    }

    @Test
    void aSessionStoreThatCannotWriteIsDegradedAndTheInstanceStaysUp() {
        doThrow(new IllegalStateException("read-only file system")).when(sessionStore).verifyWritable();

        HealthCheckResponse response = check.call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals("sessions", response.getData().orElseThrow().get("degraded"));
    }
}

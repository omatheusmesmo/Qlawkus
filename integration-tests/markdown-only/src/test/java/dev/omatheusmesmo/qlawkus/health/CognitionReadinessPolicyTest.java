package dev.omatheusmesmo.qlawkus.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.eclipse.microprofile.health.HealthCheckResponse;
import org.junit.jupiter.api.BeforeEach;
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
 * Pins the parts of the readiness policy that a real volume cannot easily stage: what is skipped,
 * not just what is reported. Lives here rather than in {@code client/deployment} because health is
 * an optional dependency of the client, and building a response needs its provider.
 */
class CognitionReadinessPolicyTest {

    private final SoulStore soulStore = mock(SoulStore.class);
    private final UserProfileStore userProfileStore = mock(UserProfileStore.class);
    private final SkillStore skillStore = mock(SkillStore.class);
    private final WorkingMemoryStore workingMemoryStore = mock(WorkingMemoryStore.class);
    private final FactStore factStore = mock(FactStore.class);
    private final EpisodicStore episodicStore = mock(EpisodicStore.class);
    private final OwnerChatStore ownerChatStore = mock(OwnerChatStore.class);
    private final SessionStore sessionStore = mock(SessionStore.class);
    private final ApprovalStore approvalStore = mock(ApprovalStore.class);
    private final SkillsConfig skillsConfig = mock(SkillsConfig.class);
    private final CognitionReadinessCheck check = new CognitionReadinessCheck(soulStore, userProfileStore, skillStore,
            workingMemoryStore, factStore, episodicStore, mock(ScheduledTaskStore.class), ownerChatStore, sessionStore,
            mock(DurableTaskStateStore.class), mock(FeedbackStore.class), skillsConfig, approvalStore,
            mock(JournalDays.class));

    @BeforeEach
    void enableSkills() {
        when(skillsConfig.enabled()).thenReturn(true);
    }

    @Test
    void disabledSkillsAreNeitherProbedNorReported() {
        when(skillsConfig.enabled()).thenReturn(false);
        when(skillStore.index()).thenThrow(new IllegalStateException("broken skill root"));
        doThrow(new IllegalStateException("broken skill root")).when(skillStore).verifyWritable();

        HealthCheckResponse response = check.call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus(),
                "no turn reads the skill index when skills are off, so it cannot block readiness");
        assertFalse(data(response).containsKey("skills"), "nothing to report about a disabled store");
        assertFalse(data(response).containsKey("degraded"));
        verify(skillStore, never()).index();
        verify(skillStore, never()).verifyWritable();
    }

    @Test
    void anInstanceThatCannotServeSkipsTheLearningProbes() {
        doThrow(new IllegalStateException("read-only")).when(workingMemoryStore).verifyWritable();

        HealthCheckResponse response = check.call();

        assertEquals(HealthCheckResponse.Status.DOWN, response.getStatus());
        verify(factStore, never()).verifyWritable();
        verify(episodicStore, never()).verifyWritable();
        verify(skillStore, never()).verifyWritable();
        verify(soulStore, never()).verifyWritable();
        verify(userProfileStore, never()).verifyWritable();
        verify(ownerChatStore, never()).verifyWritable();
        verify(sessionStore, never()).verifyWritable();
        verify(approvalStore, never()).verifyWritable();
    }

    private static Map<String, Object> data(HealthCheckResponse response) {
        return response.getData().orElse(Map.of());
    }
}

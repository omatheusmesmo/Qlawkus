package dev.omatheusmesmo.qlawkus.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Map;

import org.eclipse.microprofile.health.HealthCheckResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.approval.ApprovalStore;
import dev.omatheusmesmo.qlawkus.cognition.JournalDays;
import dev.omatheusmesmo.qlawkus.cognition.JournalDays.Outcome;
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
 * A day without a journal is a warning on readiness, not a failure: the agent answers all the same, and the
 * line names the day and the class of the cause until a later run writes the journal.
 */
class JournalHealthTest {

    private static final LocalDate DAY = LocalDate.of(2026, 8, 20);

    private JournalDays days;
    private CognitionReadinessCheck check;

    @BeforeEach
    void setUp(@TempDir Path directory) {
        days = new JournalDays(directory);
        SkillsConfig skillsConfig = mock(SkillsConfig.class);
        when(skillsConfig.enabled()).thenReturn(false);
        check = new CognitionReadinessCheck(mock(SoulStore.class), mock(UserProfileStore.class), mock(SkillStore.class),
                mock(WorkingMemoryStore.class), mock(FactStore.class), mock(EpisodicStore.class),
                mock(ScheduledTaskStore.class), mock(OwnerChatStore.class), mock(SessionStore.class),
                mock(DurableTaskStateStore.class), mock(FeedbackStore.class), skillsConfig, mock(ApprovalStore.class),
                days);
    }

    @Test
    void aFailedDayIsAWarningThatNamesTheDayAndTheCauseAndTheInstanceStaysUp() {
        days.record(DAY, Outcome.FAILED, "SocketTimeoutException");

        HealthCheckResponse response = check.call();

        assertEquals(HealthCheckResponse.Status.UP, response.getStatus());
        assertEquals("2026-08-20 (SocketTimeoutException)", response.getData().orElseThrow().get("journalFailedDays"));
    }

    @Test
    void theWarningClearsOnceARetrySucceeds() {
        days.record(DAY, Outcome.FAILED, "SocketTimeoutException");
        days.record(DAY, Outcome.OK, "");

        HealthCheckResponse response = check.call();

        assertFalse(response.getData().orElse(Map.of()).containsKey("journalFailedDays"));
    }
}

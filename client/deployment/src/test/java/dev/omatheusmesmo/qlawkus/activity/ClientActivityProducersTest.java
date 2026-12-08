package dev.omatheusmesmo.qlawkus.activity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.langchain4j.model.chat.ChatModel;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.cognition.EpisodicConsolidatorJob;
import dev.omatheusmesmo.qlawkus.cognition.MemoryCurationJob;
import dev.omatheusmesmo.qlawkus.cognition.MemoryReviewJob;
import dev.omatheusmesmo.qlawkus.cognition.SkillCurationJob;
import dev.omatheusmesmo.qlawkus.cognition.SkillLifecycleJob;
import dev.omatheusmesmo.qlawkus.routine.Routine;
import dev.omatheusmesmo.qlawkus.routine.RoutineOutcome;
import dev.omatheusmesmo.qlawkus.routine.RoutineRunner;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;
import dev.omatheusmesmo.qlawkus.task.TaskView;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class ClientActivityProducersTest {

    @Inject
    ActivityLog activityLog;

    @Inject
    DynamicTaskScheduler tasks;

    @Inject
    RoutineRunner routines;

    @Inject
    MemoryReviewJob memoryReview;

    @Inject
    MemoryCurationJob memoryCuration;

    @Inject
    EpisodicConsolidatorJob consolidator;

    @Inject
    SkillCurationJob skillCuration;

    @Inject
    SkillLifecycleJob skillLifecycle;

    @InjectMock
    AgentRunner agentRunner;

    @InjectMock
    ChatModel chatModel;

    @InjectMock
    OwnerChatDirectory owners;

    @Test
    void scheduledTaskExecutionRecordsOutcomeWithoutTaskText() {
        String secretInstruction = "Unique task instruction never stored in activity";
        when(agentRunner.chat(anyString(), anyString())).thenReturn("Reminder sent.");
        TaskView created = tasks.create("telegram:42", new TaskDestination("telegram", "42"),
                secretInstruction, "0 0 9 * * ? 2099");
        String taskId = created.task().id();
        try {
            tasks.fire(taskId);

            List<ActivityEntry> entries = activityLog.recent(new ActivityQuery(ActivityKind.SCHEDULED_TASK, null, 20));
            ActivityEntry match = entries.stream()
                    .filter(entry -> taskId.equals(entry.name()))
                    .findFirst()
                    .orElseThrow();
            assertEquals("queued", match.outcome());
            assertEquals("telegram", match.destination());
            assertEquals("telegram:42", match.conversationId());
            assertFalse(match.name().contains("Unique"));
        } finally {
            tasks.cancel(taskId);
        }
    }

    @Test
    void routineRunRecordsOutcomeDestinationAndConversation() {
        when(owners.mostRecent()).thenReturn(Optional.of(new OwnerChat("discord", "chan-7", Instant.EPOCH)));
        when(agentRunner.chat(anyString(), anyString())).thenReturn("Weekly summary ready.");

        RoutineOutcome outcome = routines.runNow(Routine.WEEKLY);

        assertEquals(RoutineOutcome.SENT, outcome);
        List<ActivityEntry> entries = activityLog.recent(new ActivityQuery(ActivityKind.ROUTINE, null, 20));
        ActivityEntry match = entries.stream()
                .filter(entry -> "routine-weekly".equals(entry.name()))
                .findFirst()
                .orElseThrow();
        assertEquals("sent", match.outcome());
        assertEquals("discord", match.destination());
        assertTrue(match.conversationId() != null && !match.conversationId().isBlank());
    }

    @Test
    void scheduledCognitionAndSkillJobsRecordActivityEntries() {
        memoryReview.reviewNow();
        memoryCuration.curateProfile();
        consolidator.consolidateNow();
        skillCuration.curateNow();
        skillLifecycle.sweepNow();

        List<ActivityEntry> jobs = activityLog.recent(new ActivityQuery(ActivityKind.JOB, null, 50));
        List<String> names = jobs.stream().map(ActivityEntry::name).toList();
        assertTrue(names.contains("memory-review"));
        assertTrue(names.contains("memory-curation"));
        assertTrue(names.contains("episodic-consolidator"));
        assertTrue(names.contains("skill-curation"));
        assertTrue(names.contains("skill-lifecycle"));
        jobs.forEach(entry -> {
            assertNull(entry.destination());
            assertNull(entry.conversationId());
        });
    }
}

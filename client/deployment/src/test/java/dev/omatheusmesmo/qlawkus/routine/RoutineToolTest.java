package dev.omatheusmesmo.qlawkus.routine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.inject.Inject;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

@QuarkusTest
@TestProfile(RoutineToolTest.OneOn.class)
class RoutineToolTest {

    public static class OneOn implements QuarkusTestProfile {

        @Override
        public Map<String, String> getConfigOverrides() {
            return Map.of("qlawkus.routines.weekly.enabled", "true", "qlawkus.routines.weekly.cron", "0 30 17 ? * THU",
                    "qlawkus.routines.weekly.time-zone", "Europe/Lisbon", "qlawkus.routines.weekly.prompt",
                    "Sum up the example week.");
        }
    }

    @Inject
    @QlawTool
    RoutineTool tool;

    @Inject
    Scheduler scheduler;

    @InjectMock
    AgentRunner agent;

    @InjectMock
    OwnerChatDirectory owners;

    @BeforeEach
    void knownChat() {
        when(owners.mostRecent()).thenReturn(Optional.of(new OwnerChat("telegram", "example-chat", Instant.EPOCH)));
    }

    @Test
    void showsWhatEachRoutineWouldDoWhetherOrNotItIsOn() {
        String weekly = section("weekly report");
        assertTrue(weekly.contains(" | on | "), weekly);
        assertTrue(weekly.contains("0 30 17 ? * THU, Europe/Lisbon"), weekly);
        assertTrue(weekly.contains("T17:30"), weekly);
        assertTrue(weekly.contains("telegram"), weekly);
        assertTrue(weekly.contains("Sum up the example week."), weekly);
        assertTrue(weekly.contains("say plainly what you could not read"), weekly);
        assertFalse(weekly.contains("example-chat"), "the id of a chat is not for the model");

        String morning = section("Monday briefing");
        assertTrue(morning.contains(" | off, so it does nothing when it is due | "), morning);
        assertTrue(morning.contains("this week's meetings"), morning);
    }

    @Test
    void saysWhenThereIsNowhereToSendIt() {
        when(owners.mostRecent()).thenReturn(Optional.empty());

        assertTrue(section("weekly report").contains("no known chat"));
    }

    @Test
    void lookingNeitherRunsNorMovesARoutine() {
        List<Instant> before = nextRuns();

        tool.viewRoutines();

        assertEquals(before, nextRuns());
        verifyNoInteractions(agent);
    }

    private String section(String title) {
        return Arrays.stream(tool.viewRoutines().split("(?m)^## ")).filter(part -> part.startsWith(title)).findFirst()
                .orElseThrow();
    }

    private List<Instant> nextRuns() {
        return Arrays.stream(Routine.values()).map(routine -> scheduler.getScheduledJob(routine.job()).getNextFireTime())
                .toList();
    }
}

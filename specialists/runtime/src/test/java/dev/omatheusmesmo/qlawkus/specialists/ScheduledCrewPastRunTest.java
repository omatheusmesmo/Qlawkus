package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.task.PastRun;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;

class ScheduledCrewPastRunTest {

    private static final Instant NOW = Instant.parse("2026-01-01T09:00:00Z");

    @Test
    void aFinishedCrewGivesItsRequestAndTheChatItStartedFrom() {
        Crew crew = crew(new CrewOrigin("telegram:42", "telegram", "42"), "Compare the vendors", WorkerState.DONE,
                WorkerState.FAILED);

        assertEquals(Optional.of(new PastRun("Compare the vendors", "telegram:42",
                new TaskDestination("telegram", "42"))), SpecialistsScheduledCrewStarter.pastRun(crew));
    }

    @Test
    void aCrewStartedWithoutAChatAnswersInItsConversation() {
        Crew crew = crew(new CrewOrigin("rest", "rest", null), "Compare the vendors", WorkerState.DONE);

        assertEquals(TaskDestination.CONVERSATION,
                SpecialistsScheduledCrewStarter.pastRun(crew).orElseThrow().destination());
    }

    @Test
    void aRunningCrewACrewThatDidNothingAndOneWithNoRequestAreNotRuns() {
        CrewOrigin origin = new CrewOrigin("telegram:42", "telegram", "42");

        assertTrue(SpecialistsScheduledCrewStarter.pastRun(crew(origin, "x", WorkerState.DONE, WorkerState.RUNNING))
                .isEmpty());
        assertTrue(SpecialistsScheduledCrewStarter.pastRun(crew(origin, "x", WorkerState.FAILED,
                WorkerState.CANCELLED)).isEmpty());
        assertTrue(SpecialistsScheduledCrewStarter.pastRun(crew(origin, null, WorkerState.DONE)).isEmpty());
    }

    private static Crew crew(CrewOrigin origin, String request, WorkerState... states) {
        List<CrewWorker> workers = Arrays.stream(states)
                .map(state -> new CrewWorker("w" + state.ordinal(), "brief", null, SpecialistsConfig.Tier.DEFAULT,
                        state, NOW, NOW, NOW, null, null, List.of()))
                .toList();
        return new Crew("crew-1", "Vendors", "owner", NOW, origin, false, workers, 0L, request, null);
    }
}

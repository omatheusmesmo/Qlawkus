package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.waiting.WaitingItem;
import dev.omatheusmesmo.qlawkus.waiting.WaitingKind;

class CrewWaitingTest {

    private static final Instant NOW = Instant.parse("2027-01-01T12:00:00Z");

    @Test
    void aQuestionOfARunningWorkerShows() {
        Crew crew = crew(worker("writer", WorkerState.RUNNING, question("q1", "Which folder should I use?")));

        List<WaitingItem> items = CrewWaiting.items(List.of(crew));

        assertEquals(1, items.size());
        assertEquals(WaitingKind.CREW_QUESTION, items.getFirst().kind());
        assertTrue(items.getFirst().summary().contains("Which folder"));
        assertEquals("/console/crews/crew-1", items.getFirst().href());
        assertFalse(items.getFirst().dismissible());
    }

    @Test
    void aQuestionOfAnInterruptedWorkerDoesNotShow() {
        Crew crew = crew(worker("writer", WorkerState.INTERRUPTED, question("q1", "Which folder should I use?")));

        List<WaitingItem> items = CrewWaiting.items(List.of(crew));

        assertEquals(1, items.size());
        assertEquals(WaitingKind.INTERRUPTED, items.getFirst().kind());
        assertTrue(items.stream().noneMatch(item -> item.kind() == WaitingKind.CREW_QUESTION));
    }

    @Test
    void aFailedCrewShowsUntilItIsRetried() {
        Crew failed = crew(worker("writer", WorkerState.FAILED, null));
        assertEquals(WaitingKind.CREW_STOPPED, CrewWaiting.items(List.of(failed)).getFirst().kind());
        assertTrue(CrewWaiting.items(List.of(failed)).getFirst().dismissible());

        Crew retried = crew(worker("writer", WorkerState.QUEUED, null));
        assertTrue(CrewWaiting.items(List.of(retried)).isEmpty());
    }

    @Test
    void anInterruptedCrewShowsAsInterrupted() {
        Crew crew = crew(worker("writer", WorkerState.INTERRUPTED, null),
                worker("reader", WorkerState.FAILED, null));

        List<WaitingItem> items = CrewWaiting.items(List.of(crew));

        assertEquals(1, items.size());
        assertEquals(WaitingKind.INTERRUPTED, items.getFirst().kind());
        assertTrue(items.getFirst().dismissible());
    }

    @Test
    void aBriefOrAResultNeverEntersTheSummary() {
        CrewWorker failed = new CrewWorker("writer", "Use token sk-exampletokenvalue123456", CrewGrant.READ_ONLY,
                SpecialistsConfig.Tier.DEFAULT, WorkerState.FAILED, NOW, NOW, NOW.plusSeconds(5),
                "result sk-exampletokenvalue123456", "error sk-exampletokenvalue123456", List.of());
        Crew crew = new Crew("crew-1", "Example crew", "owner", NOW, origin(), true, List.of(failed), 0, null, null);

        String summary = CrewWaiting.items(List.of(crew)).getFirst().summary();
        assertTrue(summary.contains("Example crew"));
        assertFalse(summary.contains("sk-exampletokenvalue123456"));
    }

    private static Crew crew(CrewWorker... workers) {
        return new Crew("crew-1", "Example crew", "owner", NOW, origin(), false, List.of(workers), 0, null, null);
    }

    private static CrewOrigin origin() {
        return new CrewOrigin("telegram:42", "telegram", "42");
    }

    private static CrewWorker worker(String name, WorkerState state, CrewQuestion question) {
        Instant finished = state == WorkerState.RUNNING || state == WorkerState.QUEUED ? null : NOW.plusSeconds(8);
        Instant started = state == WorkerState.QUEUED ? null : NOW;
        List<CrewQuestion> questions = question == null ? List.of() : List.of(question);
        return new CrewWorker(name, "brief", CrewGrant.READ_ONLY, SpecialistsConfig.Tier.DEFAULT, List.of(), false,
                state, NOW, started, finished, null, state == WorkerState.FAILED ? "IllegalStateException" : null,
                List.of(), 0L, questions, List.of(), 0, false);
    }

    private static CrewQuestion question(String id, String text) {
        return new CrewQuestion(id, text, List.of(), QuestionState.PENDING, NOW.plusSeconds(2), null, null, null, null,
                null, null);
    }
}

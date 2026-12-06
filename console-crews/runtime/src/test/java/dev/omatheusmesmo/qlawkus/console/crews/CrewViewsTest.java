package dev.omatheusmesmo.qlawkus.console.crews;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.omatheusmesmo.qlawkus.specialists.Crew;
import dev.omatheusmesmo.qlawkus.specialists.CrewAccess;
import dev.omatheusmesmo.qlawkus.specialists.CrewApproval;
import dev.omatheusmesmo.qlawkus.specialists.CrewGrant;
import dev.omatheusmesmo.qlawkus.specialists.CrewOrigin;
import dev.omatheusmesmo.qlawkus.specialists.CrewWorker;
import dev.omatheusmesmo.qlawkus.specialists.SpecialistsConfig.Tier;
import dev.omatheusmesmo.qlawkus.specialists.WorkerState;
import java.lang.reflect.RecordComponent;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class CrewViewsTest {

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");
    private static final ZoneId ZONE = ZoneId.of("America/Sao_Paulo");
    private static final CrewOrigin REST = new CrewOrigin("qlawkus-rest", null, null);
    private static final CrewGrant READ = new CrewGrant(CrewAccess.READ, List.of());

    @Test
    void activeCrewsComeBeforeFinishedOnesAndKeepTheOrderTheyWereGiven() {
        Crew finished = crew("a".repeat(16), T0, worker("a", WorkerState.DONE, T0, T0.plusSeconds(5)));
        Crew running = crew("b".repeat(16), T0.minusSeconds(60), worker("b", WorkerState.RUNNING, T0, null));
        Crew queued = crew("c".repeat(16), T0.minusSeconds(120), worker("c", WorkerState.QUEUED, null, null));

        List<CrewRow> rows = CrewViews.rows(List.of(finished, running, queued), T0, ZONE);

        assertEquals(List.of("b".repeat(16), "c".repeat(16), "a".repeat(16)),
                rows.stream().map(CrewRow::id).toList());
        assertTrue(rows.get(0).active());
        assertFalse(rows.get(2).active());
    }

    @Test
    void aCrewIsRunningWhileAWorkerRunsQueuedWhileOnlyQueuedWorkersRemainAndFinishedOnceEachWorkerHasSettled() {
        Crew running = crew("d".repeat(16), T0, worker("one", WorkerState.RUNNING, T0, null),
                worker("two", WorkerState.QUEUED, null, null));
        Crew queued = crew("e".repeat(16), T0, worker("one", WorkerState.QUEUED, null, null));
        Crew finished = crew("f".repeat(16), T0, worker("one", WorkerState.DONE, T0, T0.plusSeconds(1)),
                worker("two", WorkerState.CANCELLED, null, T0.plusSeconds(2)));

        assertEquals("Running", CrewViews.view(running, T0, ZONE).state());
        assertEquals("Queued", CrewViews.view(queued, T0, ZONE).state());
        assertEquals("Finished", CrewViews.view(finished, T0, ZONE).state());
        assertTrue(CrewViews.view(running, T0, ZONE).active());
        assertFalse(CrewViews.view(finished, T0, ZONE).active());
    }

    @Test
    void theSummaryCountsEachStateThatOccurs() {
        Crew crew = crew("g".repeat(16), T0,
                worker("one", WorkerState.DONE, T0, T0.plusSeconds(1)),
                worker("two", WorkerState.DONE, T0, T0.plusSeconds(1)),
                worker("three", WorkerState.FAILED, T0, T0.plusSeconds(1)),
                worker("four", WorkerState.TIMEOUT, T0, T0.plusSeconds(1)),
                worker("five", WorkerState.CANCELLED, null, T0.plusSeconds(1)),
                worker("six", WorkerState.INTERRUPTED, T0, T0.plusSeconds(1)));

        assertEquals("2 done, 1 failed, 1 timed out, 1 cancelled, 1 interrupted",
                CrewViews.view(crew, T0, ZONE).summary());
        assertEquals("2 done, 1 failed, 1 timed out, 1 cancelled, 1 interrupted",
                CrewViews.rows(List.of(crew), T0, ZONE).get(0).summary());
    }

    @Test
    void theDurationOfAnActiveCrewRunsToNowAndOfAFinishedOneStopsAtItsLastWorker() {
        Crew running = crew("h".repeat(16), T0, worker("one", WorkerState.RUNNING, T0, null));
        Crew finished = crew("i".repeat(16), T0, worker("one", WorkerState.DONE, T0, T0.plusSeconds(45)),
                worker("two", WorkerState.DONE, T0, T0.plusSeconds(125)));

        assertEquals("1m 30s", CrewViews.view(running, T0.plusSeconds(90), ZONE).duration());
        assertEquals("2m 05s", CrewViews.view(finished, T0.plusSeconds(10_000), ZONE).duration());
    }

    @Test
    void durationsReadInTheLargestUnitTheyFill() {
        assertEquals("5s", CrewViews.duration(Duration.ofSeconds(5)));
        assertEquals("2m 05s", CrewViews.duration(Duration.ofSeconds(125)));
        assertEquals("1h 02m", CrewViews.duration(Duration.ofSeconds(3725)));
    }

    @Test
    void timesAreLabelledInTheZoneTheConsoleNames() {
        Crew crew = crew("j".repeat(16), T0, worker("one", WorkerState.DONE, T0, T0.plusSeconds(1)));

        CrewRow row = CrewViews.rows(List.of(crew), T0, ZONE).get(0);

        assertEquals(T0.toString(), row.started().iso());
        assertEquals("2026-12-01 07:00:00", row.started().local());
        assertEquals("America/Sao_Paulo", row.started().zone());
    }

    @Test
    void anApprovalLinksToItsRowOnTheApprovalsPage() {
        CrewApproval approval = new CrewApproval("req-7", "scheduleTask", "APPROVED", "scheduled", T0);
        CrewWorker worker = new CrewWorker("one", "brief", READ, Tier.DEFAULT, WorkerState.DONE, T0, T0, T0.plusSeconds(1), null, null,
                List.of(approval));
        Crew crew = crew("k".repeat(16), T0, worker);

        WorkerView view = CrewViews.view(crew, T0, ZONE).workers().get(0);

        assertEquals(1, view.approvals().size());
        assertEquals("/console/approvals#approval-req-7", view.approvals().get(0).href());
        assertEquals("APPROVED", view.approvals().get(0).status());
        assertEquals("scheduleTask", view.approvals().get(0).tool());
    }

    @Test
    void theOriginNamesTheChatProviderRestOrScheduleInsteadOfAnIdentifier() {
        assertEquals("Chat: telegram", origin(new CrewOrigin("telegram:42", "telegram", "42")));
        assertEquals("REST", origin(new CrewOrigin("qlawkus-rest", null, null)));
        assertEquals("Schedule", origin(new CrewOrigin("qlawkus-task-0123456789ab", null, null)));
        assertEquals("Shared chat", origin(new CrewOrigin("qlawkus-shared", null, null)));
        assertEquals("Other", origin(new CrewOrigin("qlawkus-heartbeat", null, null)));
    }

    @Test
    void theGrantSaysWhatTheWorkerMayUseAndWhichToolsItWasLimitedTo() {
        assertEquals("read", CrewViews.grant(READ));
        assertEquals("execute (only readFile, runCommand)",
                CrewViews.grant(new CrewGrant(CrewAccess.EXECUTE, List.of("readFile", "runCommand"))));
    }

    @Test
    void resultsAreKeptAsTextForTheTemplateToEscape() {
        String result = "<img src=\"https://example.invalid/pixel.png\"> ![p](https://example.invalid/p.png)";
        CrewWorker worker = new CrewWorker("one", "brief", READ, Tier.DEFAULT, WorkerState.DONE, T0, T0, T0.plusSeconds(1), result,
                null, List.of());
        Crew crew = crew("l".repeat(16), T0, worker);

        assertEquals(result, CrewViews.view(crew, T0, ZONE).workers().get(0).result());
    }

    @Test
    void theListRowCarriesNoBriefOrResult() {
        assertFalse(Arrays.stream(CrewRow.class.getRecordComponents())
                .map(RecordComponent::getName)
                .anyMatch(name -> name.equals("brief") || name.equals("result") || name.equals("workers")));
    }

    @Test
    void workerViewsExposeTokensUsedAndWorkerShare() {
        CrewWorker heavy = new CrewWorker("heavy", "brief", READ, Tier.DEFAULT, List.of(), false, WorkerState.CANCELLED,
                T0, T0, T0.plusSeconds(10), "partial", "budget", List.of(), 60_000);
        Crew crew = crew("n".repeat(16), T0, heavy);

        WorkerView view = CrewViews.view(crew, T0, ZONE, 50_000).workers().get(0);

        assertEquals(60_000L, view.tokens());
        assertEquals(50_000L, view.share());
    }

    private static String origin(CrewOrigin origin) {
        return CrewViews.rows(List.of(crew("m".repeat(16), T0, origin)), T0, ZONE).get(0).origin();
    }

    private static Crew crew(String id, Instant createdAt, CrewWorker... workers) {
        return new Crew(id, "title " + id.charAt(0), "owner", createdAt, REST, false, List.of(workers), 0, null, null, null);
    }

    private static Crew crew(String id, Instant createdAt, CrewOrigin origin) {
        return new Crew(id, "title", "owner", createdAt, origin, false, List.of(worker("one", WorkerState.DONE, createdAt, createdAt.plusSeconds(1))), 0, null, null, null);
    }

    private static CrewWorker worker(String name, WorkerState state, Instant started, Instant finished) {
        return new CrewWorker(name, "brief of " + name, READ, Tier.DEFAULT, state, T0, started, finished, null, null, List.of());
    }
}

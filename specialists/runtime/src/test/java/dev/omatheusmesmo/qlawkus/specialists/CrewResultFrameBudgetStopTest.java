package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.Principals;

class CrewResultFrameBudgetStopTest {

    private static final CrewOrigin CHAT = new CrewOrigin("telegram:42", "telegram", "42");
    private static final long BUDGET = 200_000;
    private static final long USED = 229_238;

    @Test
    void budgetStopListsRanWorkersStoppedByBudgetAndDependentsThatWaited() {
        Instant t0 = Instant.parse("2026-01-01T20:24:27Z");
        Instant t1 = Instant.parse("2026-01-01T20:28:03Z");
        Instant t2 = Instant.parse("2026-01-01T20:28:12Z");
        CrewWorker w1 = CrewWorker.queued("pesquisa-quarkus", "brief", CrewGrant.READ_ONLY, null, List.of(), false,
                t0).started(t0).finished(WorkerState.CANCELLED, t1, null, null);
        CrewWorker w2 = CrewWorker.queued("pesquisa-langchain4j", "brief", CrewGrant.READ_ONLY, null, List.of(), false,
                t0).started(t0).finished(WorkerState.CANCELLED, t2, null, null);
        CrewWorker w3 = CrewWorker.queued("resumo-comparativo", "brief", CrewGrant.READ_ONLY, null,
                List.of("pesquisa-quarkus", "pesquisa-langchain4j"), true, t0)
                .finished(WorkerState.CANCELLED, t2, null, null);
        Crew crew = new Crew("0123456789abcdef", "compare", Principals.OWNER, t0, CHAT, true,
                List.of(w1, w2, w3), USED, Crew.StopReason.BUDGET, "Compare stacks.", null);

        String prompt = CrewResultFrame.prompt(crew, false, BUDGET);

        assertTrue(prompt.contains("Its token budget of 200000 was reached at 229238 tokens"), prompt);
        assertTrue(prompt.contains(
                "Workers already running were stopped after their current model call"), prompt);
        assertFalse(prompt.contains("before any workers could start"), prompt);
        assertTrue(prompt.contains("started=\"yes\""), prompt);
        assertTrue(prompt.contains("stopped=\"budget\""), prompt);
        assertTrue(prompt.contains("waited-on=\"pesquisa-quarkus,pesquisa-langchain4j\""), prompt);
    }

    @Test
    void workerShareStopNamesStoppedWorkerAndIncludesPartialResult() {
        Instant t0 = Instant.parse("2026-01-01T20:24:27Z");
        Instant t1 = Instant.parse("2026-01-01T20:25:12Z");
        Instant t2 = Instant.parse("2026-01-01T20:25:30Z");
        CrewWorker heavy = CrewWorker.queued("heavy", "brief", CrewGrant.READ_ONLY, null, List.of(), false, t0)
                .started(t0).withTokens(60_000).finished(WorkerState.CANCELLED, t1, "Partial notes found.", "budget");
        CrewWorker light = CrewWorker.queued("light", "brief", CrewGrant.READ_ONLY, null, List.of(), false, t0)
                .started(t0).withTokens(10_000).finished(WorkerState.DONE, t2, "Light done.", null);
        Crew crew = new Crew("0123456789abcdef", "compare", Principals.OWNER, t0, CHAT, true,
                List.of(heavy, light), 70_000, null, "Compare stacks.", null);

        String prompt = CrewResultFrame.prompt(crew, false, 100_000, 50_000);

        assertTrue(prompt.contains("token share"), prompt);
        assertTrue(prompt.contains("stopped=\"token share\""), prompt);
        assertTrue(prompt.contains("Partial notes found."), prompt);
        assertTrue(prompt.contains("worker-max-tokens"), prompt);
    }
}

package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.omatheusmesmo.qlawkus.agent.Principals;
import dev.omatheusmesmo.qlawkus.cognition.MemorySlice;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CrewStoreTest {

    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    @TempDir
    Path state;

    @Test
    void roundTripsWorkerDependenciesAndRequiresSuccess() {
        CrewStore store = new CrewStore(state);
        CrewWorker first = CrewWorker.queued("fetch", "Fetch docs", CrewGrant.READ_ONLY,
                SpecialistsConfig.Tier.DEFAULT, List.of(), false, T0);
        CrewWorker second = CrewWorker.queued("compare", "Compare docs",
                new CrewGrant(CrewAccess.WRITE, List.of("writeFile")), SpecialistsConfig.Tier.FALLBACK,
                List.of("fetch"), true, T0);
        Crew crew = new Crew("0123456789abcdef", "research", Principals.OWNER, T0,
                new CrewOrigin("telegram:42", "telegram", "42"), false, List.of(first, second), 0, null,
                "Compare them.", null);

        store.save(crew);
        Crew loaded = store.find("0123456789abcdef").orElseThrow();

        assertEquals(List.of(), loaded.workers().get(0).after());
        assertFalse(loaded.workers().get(0).requiresSuccess());
        assertEquals(List.of("fetch"), loaded.workers().get(1).after());
        assertTrue(loaded.workers().get(1).requiresSuccess());
    }

    @Test
    void roundTripsTheMemoryAWorkerWasGiven() {
        CrewStore store = new CrewStore(state);
        CrewWorker worker = CrewWorker.queued("plan", "Plan the trip",
                new CrewGrant(CrewAccess.READ, List.of(), Set.of(MemorySlice.PROFILE, MemorySlice.FACTS)),
                SpecialistsConfig.Tier.DEFAULT, List.of(), false, T0);
        Crew crew = new Crew("0123456789abcdee", "trip", Principals.OWNER, T0,
                new CrewOrigin("telegram:42", "telegram", "42"), false, List.of(worker), 0, null, null, null);

        store.save(crew);

        assertEquals(Set.of(MemorySlice.PROFILE, MemorySlice.FACTS),
                store.find("0123456789abcdee").orElseThrow().workers().get(0).grant().memory());
    }

    @Test
    void loadsLegacyBoardWithoutDependenciesOrRequiresSuccess() throws IOException {
        Files.writeString(state.resolve("fedcba9876543210.json"), """
                {"id":"fedcba9876543210","title":"legacy","principal":"owner","createdAt":"2026-11-20T10:00:00Z",
                 "origin":{"memoryId":"m","providerId":"p","chatId":"c"},"notified":true,
                 "workers":[{"name":"a","brief":"b","grant":{"access":"READ","tools":[]},"model":"DEFAULT",
                  "state":"DONE","queuedAt":"2026-11-20T10:00:00Z","startedAt":null,"finishedAt":null,
                  "result":"r","error":null,"approvals":[]}]}
                """);
        CrewStore store = new CrewStore(state);

        Crew loaded = store.find("fedcba9876543210").orElseThrow();

        assertEquals(List.of(), loaded.workers().get(0).after());
        assertFalse(loaded.workers().get(0).requiresSuccess());
        assertEquals(Set.of(), loaded.workers().get(0).grant().memory());
        assertEquals(0L, loaded.workers().get(0).tokens());
    }

    @Test
    void roundTripsWorkerTokens() {
        CrewStore store = new CrewStore(state);
        CrewWorker worker = CrewWorker.queued("scan", "Scan files", CrewGrant.READ_ONLY,
                SpecialistsConfig.Tier.DEFAULT, List.of(), false, T0).withTokens(12_345L);
        Crew crew = new Crew("0123456789abcdff", "tokens", Principals.OWNER, T0,
                new CrewOrigin("telegram:42", "telegram", "42"), false, List.of(worker), 12_345L, null, null, null);

        store.save(crew);
        Crew loaded = store.find("0123456789abcdff").orElseThrow();

        assertEquals(12_345L, loaded.workers().get(0).tokens());
    }
}

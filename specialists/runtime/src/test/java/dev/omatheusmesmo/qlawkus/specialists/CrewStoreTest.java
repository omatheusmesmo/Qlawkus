package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.agent.Principals;
import dev.omatheusmesmo.qlawkus.cognition.MemorySlice;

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
                new CrewOrigin("telegram:42", "telegram", "42"), false, List.of(first, second), 0,
                "Compare them.", null);

        store.save(crew);
        Crew loaded = store.find("0123456789abcdef").orElseThrow();

        assertEquals(List.of(), loaded.workers().get(0).after());
        assertFalse(loaded.workers().get(0).requiresSuccess());
        assertEquals(List.of("fetch"), loaded.workers().get(1).after());
        assertTrue(loaded.workers().get(1).requiresSuccess());
    }

    @Test
    void aRestartKeepsWhatTheCrewAndItsWorkersReadFromOutsideAndWhoStartedIt() {
        CrewStore store = new CrewStore(state);
        CrewWorker worker = CrewWorker.queued("fetch", "Fetch docs", CrewGrant.READ_ONLY, SpecialistsConfig.Tier.DEFAULT,
                T0);
        Crew crew = new Crew("0123456789abcded", "research", Principals.OWNER, T0,
                new CrewOrigin("telegram:42", "telegram", "42", true, true), false, List.of(worker.withReadOutside(), worker),
                0,
                null, null);

        store.save(crew);
        Crew loaded = store.find("0123456789abcded").orElseThrow();

        assertTrue(loaded.origin().readOutside());
        assertEquals(MessageOrigin.SCHEDULED_CREW, loaded.origin().messages());
        assertEquals(List.of(true, false), loaded.workers().stream().map(CrewWorker::readOutside).toList());
    }

    @Test
    void roundTripsTheMemoryAWorkerWasGiven() {
        CrewStore store = new CrewStore(state);
        CrewWorker worker = CrewWorker.queued("plan", "Plan the trip",
                new CrewGrant(CrewAccess.READ, List.of(), Set.of(MemorySlice.PROFILE, MemorySlice.FACTS)),
                SpecialistsConfig.Tier.DEFAULT, List.of(), false, T0);
        Crew crew = new Crew("0123456789abcdee", "trip", Principals.OWNER, T0,
                new CrewOrigin("telegram:42", "telegram", "42"), false, List.of(worker), 0, null, null);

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
        assertEquals(List.of(), loaded.workers().get(0).questions());
        assertEquals(List.of(), loaded.workers().get(0).notes());
        assertEquals(0, loaded.workers().get(0).retries());
    }

    @Test
    void roundTripsWorkerQuestionsNotesAndRetries() {
        CrewStore store = new CrewStore(state);
        CrewQuestion q = new CrewQuestion("0123456789abcdef", "Which repo?", List.of("a", "b"),
                QuestionState.ANSWERED, T0, T0.plusSeconds(5), "a", "messaging:telegram:42",
                "telegram", "42", "55");
        CrewNote note = new CrewNote("fedcba9876543210", "Focus on pricing.", NoteStatus.DELIVERED,
                T0, T0.plusSeconds(2), "messaging:telegram:42");
        CrewWorker worker = CrewWorker.queued("scan", "Scan files", CrewGrant.READ_ONLY,
                SpecialistsConfig.Tier.DEFAULT, List.of(), false, T0)
                .withQuestion(q)
                .withNote(note)
                .retried(T0.plusSeconds(10));
        Crew crew = new Crew("0123456789abcdfa", "talk", Principals.OWNER, T0,
                new CrewOrigin("telegram:42", "telegram", "42"), false, List.of(worker), 0L, null, null);

        store.save(crew);
        Crew loaded = store.find("0123456789abcdfa").orElseThrow();
        CrewWorker saved = loaded.workers().getFirst();

        assertEquals(1, saved.retries());
        assertEquals(List.of(q), saved.questions());
        assertEquals(List.of(note), saved.notes());
    }

    @Test
    void roundTripsWorkerTokens() {
        CrewStore store = new CrewStore(state);
        CrewWorker worker = CrewWorker.queued("scan", "Scan files", CrewGrant.READ_ONLY,
                SpecialistsConfig.Tier.DEFAULT, List.of(), false, T0).withTokens(12_345L);
        Crew crew = new Crew("0123456789abcdff", "tokens", Principals.OWNER, T0,
                new CrewOrigin("telegram:42", "telegram", "42"), false, List.of(worker), 12_345L, null, null);

        store.save(crew);
        Crew loaded = store.find("0123456789abcdff").orElseThrow();

        assertEquals(12_345L, loaded.workers().get(0).tokens());
    }

    @Test
    void normalizesLegacyBlankOrMissingNoteActorToOwner() throws IOException {
        Files.writeString(state.resolve("0123456789abcde0.json"), """
                {"id":"0123456789abcde0","title":"legacy-notes","principal":"owner","createdAt":"2026-11-20T10:00:00Z",
                 "origin":{"memoryId":"m","providerId":"p","chatId":"c"},"notified":false,
                 "workers":[{"name":"a","brief":"b","grant":{"access":"READ","tools":[]},"model":"DEFAULT",
                  "state":"QUEUED","queuedAt":"2026-11-20T10:00:00Z","startedAt":null,"finishedAt":null,
                  "result":null,"error":null,"approvals":[],
                  "notes":[{"id":"n1","text":"from owner","status":"QUEUED","createdAt":"2026-11-20T10:00:00Z",
                            "deliveredAt":null},
                           {"id":"n2","text":"from blank","status":"QUEUED","createdAt":"2026-11-20T10:00:01Z",
                            "deliveredAt":null,"actor":"  "},
                           {"id":"n3","text":"from agent","status":"QUEUED","createdAt":"2026-11-20T10:00:02Z",
                            "deliveredAt":null,"actor":"agent"}]}]}
                """);
        CrewStore store = new CrewStore(state);

        List<CrewNote> notes = store.find("0123456789abcde0").orElseThrow().workers().getFirst().notes();

        assertEquals(Principals.OWNER, notes.get(0).actor());
        assertEquals(Principals.OWNER, notes.get(1).actor());
        assertEquals(Principals.AGENT, notes.get(2).actor());
    }

    @Test
    void theWorktreeOfAWorkerSurvivesARestartAndABoardWithoutOneStillLoads() throws IOException {
        CrewStore store = new CrewStore(state);
        CrewWorker plain = CrewWorker.queued("plain", "Read docs", CrewGrant.READ_ONLY, SpecialistsConfig.Tier.DEFAULT,
                T0);
        CrewWorker coding = CrewWorker.queued("code", "Change code", CrewGrant.READ_ONLY, SpecialistsConfig.Tier.DEFAULT,
                T0).withWorktree(new CrewWorktree("project", "/w/.worktrees/a", "crew/a-code"));
        store.save(new Crew("0123456789abcdfa", "code", Principals.OWNER, T0,
                new CrewOrigin("telegram:42", "telegram", "42"), false, List.of(plain, coding), 0, null, null));

        List<CrewWorker> loaded = store.find("0123456789abcdfa").orElseThrow().workers();

        assertEquals(null, loaded.get(0).worktree());
        assertEquals(new CrewWorktree("project", "/w/.worktrees/a", "crew/a-code"), loaded.get(1).worktree());
        assertFalse(Files.readString(state.resolve("0123456789abcdfa.json")).contains("\"worktree\":null"));
    }
}

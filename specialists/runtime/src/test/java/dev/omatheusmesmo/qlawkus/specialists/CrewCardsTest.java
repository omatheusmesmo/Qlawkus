package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;

class CrewCardsTest {

    private static final CrewOrigin ORIGIN = new CrewOrigin("memory", "telegram", "42");

    @Test
    void aLiveChannelCardShowsTheCrewTitleAndProgress() {
        Crew crew = new Crew("7f3a", "release check", "owner", Instant.EPOCH, ORIGIN, false, List.of(
                CrewWorker.queued("a", "brief", CrewGrant.READ_ONLY, null, List.of(), false, Instant.EPOCH)),
                0, null, null, null);

        MessageCard card = CrewCards.channel(crew, CardState.WORKING);

        assertEquals(CardState.WORKING, card.state());
        assertEquals("Crew running", card.title());
        assertTrue(card.progress().isPresent());
        assertEquals(1, card.progress().orElseThrow().total());
    }

    @Test
    void theLiveCardListsEachWorkerWithTheMarkOfItsState() {
        CrewWorker queued = CrewWorker.queued("docs", "brief", CrewGrant.READ_ONLY, null, Instant.EPOCH);
        CrewWorker running = queued("build").started(Instant.EPOCH);
        CrewWorker done = queued("changelog").started(Instant.EPOCH)
                .finished(WorkerState.DONE, Instant.EPOCH.plusSeconds(72), "ok", null);
        CrewWorker timedOut = queued("vendor").started(Instant.EPOCH)
                .finished(WorkerState.TIMEOUT, Instant.EPOCH.plusSeconds(600), null, null);
        Crew crew = new Crew("7f3a", "release check", "owner", Instant.EPOCH, ORIGIN, false,
                List.of(done, running, queued, timedOut), 0, null, null, null);

        MessageCard card = CrewCards.channel(crew, CardState.WORKING);

        assertEquals(List.of(CardState.DONE, CardState.WORKING, CardState.WAITING, CardState.FAILED),
                card.fields().stream().map(field -> field.mark().orElseThrow()).toList());
        assertTrue(card.fields().get(0).value().value().startsWith("changelog"), card.fields().get(0).value().value());
        assertTrue(card.fields().get(3).value().value().contains("timeout"), card.fields().get(3).value().value());
        assertTrue(card.fields().get(0).value() instanceof UntrustedText);
    }

    @Test
    void theFinishedCardMarksEachWorkerToo() {
        CrewWorker done = queued("a").started(Instant.EPOCH).finished(WorkerState.DONE, Instant.EPOCH, "ok", null);
        CrewWorker failed = queued("b").started(Instant.EPOCH)
                .finished(WorkerState.FAILED, Instant.EPOCH, null, "IllegalStateException");
        Crew crew = new Crew("7f3a", "release check", "owner", Instant.EPOCH, ORIGIN, false, List.of(done, failed),
                12, null, null, null);

        MessageCard card = CrewCards.finished(crew, 100);

        assertEquals(List.of(CardState.DONE, CardState.FAILED),
                card.fields().stream().map(field -> field.mark().orElseThrow()).toList());
    }

    private static CrewWorker queued(String name) {
        return CrewWorker.queued(name, "brief", CrewGrant.READ_ONLY, null, Instant.EPOCH);
    }

    @Test
    void aLongTitleFromTheModelIsBoundedSoTheCardFitsOnAPlatform() {
        MessageCard card = CrewCards.finished(crew("x".repeat(400), null), 100);

        String title = card.title();
        assertTrue(title.length() <= 120, "a 400 character title shrinks to a bounded line, got " + title.length());
        assertTrue(title.endsWith("…"));
    }

    @Test
    void aCrewStoppedByItsTokenBudgetSaysSoInTheCard() {
        Crew crew = crew("release check", Crew.StopReason.BUDGET, 55_000);
        CrewWorker ran = CrewWorker.queued("scan", "brief", CrewGrant.READ_ONLY, null, List.of(), false, Instant.EPOCH)
                .started(Instant.EPOCH).finished(WorkerState.CANCELLED, Instant.EPOCH.plusSeconds(200), null, null);
        crew = new Crew(crew.id(), crew.title(), crew.principal(), crew.createdAt(), crew.origin(), crew.notified(),
                List.of(ran), 55_000, Crew.StopReason.BUDGET, crew.request(), crew.summary());
        MessageCard card = CrewCards.finished(crew, 50_000);

        assertEquals("Stopped: token budget of 50000 reached at 55000 tokens.", card.lines().get(1).value());
        assertTrue(card.fields().getFirst().value().value().contains("ran 3m20s"));
        assertTrue(card.fields().getFirst().value().value().contains("stopped: budget"));
    }

    @Test
    void aFinishedCardWithSummaryCarriesWorkersAndSummaryAsUntrustedText() {
        CrewWorker done = new CrewWorker("a", "brief", null, SpecialistsConfig.Tier.DEFAULT, WorkerState.DONE,
                Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, "ok", null, List.of());
        Crew crew = new Crew("7f3a", "release check", "owner", Instant.EPOCH, ORIGIN, false, List.of(done), 12, null,
                null, null);
        MessageCard card = CrewCards.finished(crew, 100, "All green.");

        assertEquals("release check", card.title());
        assertTrue(card.lines().stream().anyMatch(line -> "All green.".equals(line.value())));
        assertEquals("a (DONE, 0/100 tokens)", card.fields().getFirst().value().value());
    }

    @Test
    void aFinishedCardShowsEachWorkersTokensShareAndTokenShareStop() {
        CrewWorker heavy = CrewWorker.queued("heavy", "brief", CrewGrant.READ_ONLY, null, List.of(), false,
                Instant.EPOCH).started(Instant.EPOCH).withTokens(60_000)
                .finished(WorkerState.CANCELLED, Instant.EPOCH.plusSeconds(30), "partial", "budget");
        CrewWorker light = CrewWorker.queued("light", "brief", CrewGrant.READ_ONLY, null, List.of(), false,
                Instant.EPOCH).started(Instant.EPOCH).withTokens(10_000)
                .finished(WorkerState.DONE, Instant.EPOCH.plusSeconds(20), "ok", null);
        Crew crew = new Crew("7f3a", "release check", "owner", Instant.EPOCH, ORIGIN, false,
                List.of(heavy, light), 70_000, null, null, null);

        MessageCard card = CrewCards.finished(crew, 100_000, 50_000, null);

        String heavyLabel = card.fields().get(0).value().value();
        String lightLabel = card.fields().get(1).value().value();
        assertTrue(heavyLabel.contains("stopped: token share"), heavyLabel);
        assertTrue(heavyLabel.contains("60000/50000 tokens"), heavyLabel);
        assertTrue(lightLabel.contains("10000/50000 tokens"), lightLabel);
    }

    private static Crew crew(String title, Crew.StopReason reason) {
        return crew(title, reason, 0);
    }

    private static Crew crew(String title, Crew.StopReason reason, long tokens) {
        return new Crew("7f3a", title, "owner", Instant.EPOCH, ORIGIN, false, List.of(), tokens, reason, null, null);
    }
}

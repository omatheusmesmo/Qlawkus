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
                0, null, null);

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
                List.of(done, running, queued, timedOut), 0, null, null);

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
                12, null, null);

        MessageCard card = CrewCards.finished(crew);

        assertEquals(List.of(CardState.DONE, CardState.FAILED),
                card.fields().stream().map(field -> field.mark().orElseThrow()).toList());
    }

    private static CrewWorker queued(String name) {
        return CrewWorker.queued(name, "brief", CrewGrant.READ_ONLY, null, Instant.EPOCH);
    }

    @Test
    void aLongTitleFromTheModelIsBoundedSoTheCardFitsOnAPlatform() {
        MessageCard card = CrewCards.finished(crew("x".repeat(400), 0));

        String title = card.title();
        assertTrue(title.length() <= 120, "a 400 character title shrinks to a bounded line, got " + title.length());
        assertTrue(title.endsWith("…"));
    }

    @Test
    void aFinishedCardWithSummaryCarriesWorkersAndSummaryAsUntrustedText() {
        CrewWorker done = new CrewWorker("a", "brief", null, SpecialistsConfig.Tier.DEFAULT, WorkerState.DONE,
                Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, "ok", null, List.of());
        Crew crew = new Crew("7f3a", "release check", "owner", Instant.EPOCH, ORIGIN, false, List.of(done), 12,
                null, null);
        MessageCard card = CrewCards.finished(crew, "All green.");

        assertEquals("release check", card.title());
        assertTrue(card.lines().stream().anyMatch(line -> "All green.".equals(line.value())));
        assertEquals("a (DONE)", card.fields().getFirst().value().value());
    }

    @Test
    void aFinishedCardShowsEachWorkersTokensWhenRecorded() {
        CrewWorker heavy = CrewWorker.queued("heavy", "brief", CrewGrant.READ_ONLY, null, List.of(), false,
                Instant.EPOCH).started(Instant.EPOCH).withTokens(60_000)
                .finished(WorkerState.DONE, Instant.EPOCH.plusSeconds(30), "done", null);
        CrewWorker light = CrewWorker.queued("light", "brief", CrewGrant.READ_ONLY, null, List.of(), false,
                Instant.EPOCH).started(Instant.EPOCH).withTokens(10_000)
                .finished(WorkerState.DONE, Instant.EPOCH.plusSeconds(20), "ok", null);
        Crew crew = new Crew("7f3a", "release check", "owner", Instant.EPOCH, ORIGIN, false,
                List.of(heavy, light), 70_000, null, null);

        MessageCard card = CrewCards.finished(crew);

        String heavyLabel = card.fields().get(0).value().value();
        String lightLabel = card.fields().get(1).value().value();
        assertTrue(heavyLabel.contains("60000 tokens"), heavyLabel);
        assertTrue(lightLabel.contains("10000 tokens"), lightLabel);
    }

    private static Crew crew(String title, long tokens) {
        return new Crew("7f3a", title, "owner", Instant.EPOCH, ORIGIN, false, List.of(), tokens, null, null);
    }
}

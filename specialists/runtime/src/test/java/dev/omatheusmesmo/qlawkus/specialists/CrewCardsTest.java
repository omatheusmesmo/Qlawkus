package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class CrewCardsTest {

    private static final CrewOrigin ORIGIN = new CrewOrigin("memory", "telegram", "42");

    @Test
    void aLiveChannelCardShowsProgressAndTheCrewTitleOnly() {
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
    void aLongTitleFromTheModelIsBoundedSoTheCardFitsOnAPlatform() {
        MessageCard card = CrewCards.finished(crew("x".repeat(400), null), 100);

        String title = card.lines().get(0).value();
        assertTrue(title.length() <= 120, "a 400 character title shrinks to a bounded line, got " + title.length());
        assertTrue(title.endsWith("…"));
    }

    @Test
    void aCrewStoppedByItsTokenBudgetSaysSoInTheCard() {
        MessageCard card = CrewCards.finished(crew("release check", Crew.StopReason.BUDGET), 100);

        assertEquals("Stopped: token budget of 100 reached.", card.lines().get(1).value());
    }

    private static Crew crew(String title, Crew.StopReason reason) {
        return new Crew("7f3a", title, "owner", Instant.EPOCH, ORIGIN, false, List.of(), 0, reason, null, null);
    }
}

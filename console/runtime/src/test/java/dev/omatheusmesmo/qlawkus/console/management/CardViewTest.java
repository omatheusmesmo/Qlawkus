package dev.omatheusmesmo.qlawkus.console.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;

class CardViewTest {

    private static final Map<CardState, String> CLASSES = Map.of(
            CardState.WORKING, "working",
            CardState.DONE, "done",
            CardState.NEEDS_YOU, "needs-you",
            CardState.FAILED, "failed",
            CardState.WAITING, "waiting");

    @Test
    void everyStateKeepsItsBrandMarkAndHasItsOwnStyleClass() {
        for (CardState state : CardState.values()) {
            CardView view = CardView.from(MessageCard.builder(CardKind.NOTICE, state, "Title").build());

            assertEquals(BrandMarks.of(state), view.mark(), state.name());
            assertEquals(CLASSES.get(state), view.stateClass(), state.name());
        }
    }

    @Test
    void linesFieldsProgressAndFooterAreCarriedAsPlainText() {
        MessageCard card = MessageCard.builder(CardKind.CREW, CardState.WORKING, "Crew research")
                .line(new OwnedText("Working on it"))
                .line(new UntrustedText("a <b>worker</b> asked"))
                .field(CardState.DONE, "Worker", new UntrustedText("<script>x</script>"))
                .field("Crew", new OwnedText("7f3a"))
                .progress(2, 4)
                .footer("crew 7f3a")
                .build();

        CardView view = CardView.from(card);

        assertEquals("Crew research", view.title());
        assertEquals("crew", view.kind());
        assertEquals(List.of("Working on it", "a <b>worker</b> asked"), view.lines());
        assertEquals(2, view.fields().size());
        assertEquals(BrandMarks.DONE, view.fields().get(0).mark());
        assertEquals("<script>x</script>", view.fields().get(0).value());
        assertEquals("", view.fields().get(1).mark());
        assertEquals(BrandMarks.progress(2, 4), view.progress());
        assertEquals("crew 7f3a", view.footer());
    }

    @Test
    void aCardWithoutProgressOrFooterLeavesThemOut() {
        CardView view = CardView.from(MessageCard.builder(CardKind.NOTICE, CardState.WAITING, "Notice").build());

        assertTrue(view.lines().isEmpty());
        assertTrue(view.fields().isEmpty());
        assertNull(view.progress());
        assertNull(view.footer());
    }
}

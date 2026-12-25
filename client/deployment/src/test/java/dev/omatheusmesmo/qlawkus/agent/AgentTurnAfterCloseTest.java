package dev.omatheusmesmo.qlawkus.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Work registered on a turn runs once, after the turn closed, whatever the outcome. */
class AgentTurnAfterCloseTest {

    @Test
    void registeredWorkRunsOnceAfterTheTurnClosesInRegistrationOrder() {
        AgentTurn turn = AgentTurn.open("after-close-1", "telegram", false);
        List<String> ran = new ArrayList<>();

        assertTrue(turn.afterClose(() -> ran.add("first")));
        assertTrue(turn.afterClose(() -> ran.add("second")));
        assertEquals(List.of(), ran);

        turn.close("ok");
        turn.close("ok");

        assertEquals(List.of("first", "second"), ran);
    }

    @Test
    void workRunsAfterAFailedCloseToo() {
        AgentTurn turn = AgentTurn.open("after-close-2", "telegram", false);
        List<String> ran = new ArrayList<>();
        turn.afterClose(() -> ran.add("ran"));

        turn.close("cancelled");

        assertEquals(List.of("ran"), ran);
    }

    @Test
    void workRegisteredOnAClosedTurnIsRefusedSoTheCallerActsAtOnce() {
        AgentTurn turn = AgentTurn.open("after-close-3", "telegram", false);
        turn.close("ok");
        List<String> ran = new ArrayList<>();

        assertFalse(turn.afterClose(() -> ran.add("late")));

        assertEquals(List.of(), ran);
    }

    @Test
    void aFailingActionDoesNotStopTheNextOne() {
        AgentTurn turn = AgentTurn.open("after-close-4", "telegram", false);
        List<String> ran = new ArrayList<>();
        turn.afterClose(() -> {
            throw new IllegalStateException("boom");
        });
        turn.afterClose(() -> ran.add("next"));

        turn.close("ok");

        assertEquals(List.of("next"), ran);
    }
}

package dev.omatheusmesmo.qlawkus.specialists;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.Principals;

class CrewResultFrameTest {

    private static final CrewOrigin CHAT = new CrewOrigin("telegram:42", "telegram", "42");

    @Test
    void aCrewStoppedByItsBudgetSaysSoInTheFrame() {
        Crew stopped = crew(Crew.StopReason.BUDGET);

        String prompt = CrewResultFrame.prompt(stopped, false, 100);

        assertTrue(prompt.contains("Its token budget of 100 was reached"), prompt);
        assertTrue(prompt.contains("has finished."), prompt);
    }

    @Test
    void aCrewThatFinishedNormallyIsNotDescribedAsBudgetStopped() {
        String prompt = CrewResultFrame.prompt(crew(null), false);

        assertFalse(prompt.contains("token budget"), prompt);
    }

    private static Crew crew(Crew.StopReason stopReason) {
        return new Crew("0123456789abcdef", "release check", Principals.OWNER, Instant.EPOCH, CHAT, true, List.of(),
                0, stopReason, "Check the release.", null);
    }
}

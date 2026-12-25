package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.*;

import jakarta.inject.Inject;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentReplyStyle;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import io.quarkus.test.junit.QuarkusTest;

@QuarkusTest
class SoulLanguagePolicyTest {
    @Inject
    SoulEngine soul;

    @Test
    void ordinaryTurnsFollowCurrentOwnerLanguageWithoutSpeechFormatting() {
        String prompt = soul.getSystemMessage("language-policy-text").orElseThrow();
        assertTrue(prompt.contains("Answer in the language of the owner's current request"));
        assertFalse(prompt.contains("## Spoken conversation"));
    }

    @Test
    void aLanguageCarriedFromTheConversationIsNamedWithoutBeingImposed() {
        AgentTurn turn = AgentTurn.open("language-policy-settled", "rest", true,
                new AgentReplyStyle(AgentReplyStyle.Format.TEXT, "pt", false));
        try (var ignored = turn.bind()) {
            String prompt = soul.getSystemMessage("language-policy-settled").orElseThrow();
            assertTrue(prompt.contains("Answer in the language of the owner's current request"));
            assertTrue(prompt.contains("That language is Portuguese (pt) so far in this conversation"));
            assertFalse(prompt.contains("## Required language for this reply"));
        } finally {
            turn.close("ok");
        }
    }

    @Test
    void speechUsesTheResolvedLanguageWithoutTheAutomaticPolicy() {
        AgentTurn turn = AgentTurn.open("language-policy-speech", "rest", true, AgentReplyStyle.speech("pt"));
        try (var ignored = turn.bind()) {
            String prompt = soul.getSystemMessage("language-policy-speech").orElseThrow();
            assertFalse(prompt.contains("Answer in the language of the owner's current request"));
            assertTrue(prompt.contains("Write the entire reply in Portuguese (pt)"));
            assertTrue(prompt.indexOf("## Required language for this reply") > prompt.indexOf("## Spoken conversation"));
        } finally {
            turn.close("ok");
        }
    }
}

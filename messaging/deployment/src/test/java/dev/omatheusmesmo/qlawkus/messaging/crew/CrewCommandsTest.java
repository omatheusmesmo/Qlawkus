package dev.omatheusmesmo.qlawkus.messaging.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.crew.CrewInteraction;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;

class CrewCommandsTest {

    private static final String QID = "0123456789abcdef";
    private static final String CID = "fedcba9876543210";

    @Test
    void recognisesAnswerNoteAndCallbackCommands() {
        assertTrue(CrewCommands.isCommand("/answer " + QID + " repo-a"));
        assertTrue(CrewCommands.isCommand("/note " + CID + " skip archived"));
        assertTrue(CrewCommands.isCommand("/qc " + QID + " 0"));
        assertTrue(CrewCommands.isCommand("/retry"));
        assertTrue(CrewCommands.isCommand("/retry " + CID + " research"));
        assertFalse(CrewCommands.isCommand("hello world"));
        assertFalse(CrewCommands.isCommand("/approve " + QID));
    }

    @Test
    void rejectsUnauthorizedSenderBeforeCallingInteraction() {
        CrewInteraction interaction = mock(CrewInteraction.class);
        CrewCommands commands = new CrewCommands(interaction);

        String reply = commands.handle(msg("/answer " + QID + " yes"), m -> false);

        assertEquals("Not authorized.", reply);
        verifyNoInteractions(interaction);
    }

    @Test
    void routesAnswerNoteAndButtonSelectionWithoutModel() {
        CrewInteraction interaction = mock(CrewInteraction.class);
        when(interaction.answerQuestion(eq(QID), eq("repo a"), eq("messaging:telegram:42")))
                .thenReturn(new CrewInteraction.Outcome(true, false, "Answered question " + QID + "."));
        when(interaction.answerQuestionOption(eq(QID), eq(1), eq("messaging:telegram:42")))
                .thenReturn(new CrewInteraction.Outcome(true, false, "Answered question " + QID + "."));
        when(interaction.sendNote(eq(CID), eq("research skip archived"), eq("messaging:telegram:42")))
                .thenReturn(new CrewInteraction.Outcome(true, false, "Note queued for research."));
        CrewCommands commands = new CrewCommands(interaction);

        assertEquals("Answered question " + QID + ".",
                commands.handle(msg("/answer " + QID + " repo a"), m -> true));
        assertEquals("Answered question " + QID + ".",
                commands.handle(msg("/qc " + QID + " 1"), m -> true));
        assertEquals("Note queued for research.",
                commands.handle(msg("/note " + CID + " research skip archived"), m -> true));

        verify(interaction).answerQuestion(QID, "repo a", "messaging:telegram:42");
        verify(interaction).answerQuestionOption(QID, 1, "messaging:telegram:42");
        verify(interaction).sendNote(CID, "research skip archived", "messaging:telegram:42");
    }

    @Test
    void routesReplyToQuestionMessageAndPassesThroughUnrelatedReplies() {
        CrewInteraction interaction = mock(CrewInteraction.class);
        when(interaction.answerQuestionByMessageRef("telegram", "7", "501", "use staging", "messaging:telegram:42"))
                .thenReturn(Optional.of(new CrewInteraction.Outcome(true, false, "Answered question " + QID + ".")));
        when(interaction.answerQuestionByMessageRef("telegram", "7", "999", "normal reply", "messaging:telegram:42"))
                .thenReturn(Optional.empty());
        CrewCommands commands = new CrewCommands(interaction);

        MessagingMessage questionReply = MessagingMessage.text("telegram", "7", "42", "use staging")
                .withReplyTo("501");
        MessagingMessage unrelatedReply = MessagingMessage.text("telegram", "7", "42", "normal reply")
                .withReplyTo("999");

        assertEquals(Optional.of("Answered question " + QID + "."),
                commands.tryHandleReply(questionReply, m -> true));
        assertEquals(Optional.empty(), commands.tryHandleReply(unrelatedReply, m -> true));
        verify(interaction, times(2)).answerQuestionByMessageRef(anyString(), anyString(), anyString(), anyString(),
                anyString());
    }

    @Test
    void routesRetryCommandWithOrWithoutArgumentsAndRejectsUnauthorizedSender() {
        CrewInteraction interaction = mock(CrewInteraction.class);
        when(interaction.retryWorker(null, null, null, "messaging:telegram:42"))
                .thenReturn(new CrewInteraction.Outcome(true, false,
                        "Retried worker a. It was interrupted by a restart and may have partly run."));
        when(interaction.retryWorker(CID, "research", null, "messaging:telegram:42"))
                .thenReturn(new CrewInteraction.Outcome(true, false, "Retried worker research."));
        when(interaction.retryWorker(CID, "research", "check again", "messaging:telegram:42"))
                .thenReturn(new CrewInteraction.Outcome(true, false, "Retried worker research."));
        CrewCommands commands = new CrewCommands(interaction);

        assertEquals("Not authorized.", commands.handle(msg("/retry"), m -> false));
        verifyNoInteractions(interaction);

        assertEquals("Retried worker a. It was interrupted by a restart and may have partly run.",
                commands.handle(msg("/retry"), m -> true));
        assertEquals("Retried worker research.",
                commands.handle(msg("/retry " + CID + " research"), m -> true));
        assertEquals("Retried worker research.",
                commands.handle(msg("/retry " + CID + " research check again"), m -> true));
        assertEquals("Usage: /retry [<crew id> <worker> [note]].",
                commands.handle(msg("/retry " + CID), m -> true));

        verify(interaction).retryWorker(null, null, null, "messaging:telegram:42");
        verify(interaction).retryWorker(CID, "research", null, "messaging:telegram:42");
        verify(interaction).retryWorker(CID, "research", "check again", "messaging:telegram:42");
    }

    private static MessagingMessage msg(String text) {
        return MessagingMessage.text("telegram", "7", "42", text);
    }
}

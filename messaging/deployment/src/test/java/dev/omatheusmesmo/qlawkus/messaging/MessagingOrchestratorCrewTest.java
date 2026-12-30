package dev.omatheusmesmo.qlawkus.messaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.TurnReply;
import dev.omatheusmesmo.qlawkus.crew.CrewInteraction;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.crew.CrewCommands;

class MessagingOrchestratorCrewTest {

    private static final String QID = "0123456789abcdef";
    private static final String CID = "fedcba9876543210";

    private OrchestratorFixture orchestrator;
    private AgentService agentService;
    private AgentRunner agentRunner;
    private NotificationService notifications;
    private CrewInteraction crewInteraction;
    private MessagingAuthService auth;

    @BeforeEach
    void setUp() {
        orchestrator = new OrchestratorFixture();
        agentService = orchestrator.agentService;
        agentRunner = mock(AgentRunner.class);
        notifications = orchestrator.notificationService;
        crewInteraction = mock(CrewInteraction.class);
        auth = orchestrator.authService;
        orchestrator.crewCommands = CrewCommands.withDirect(crewInteraction);
        orchestrator.agentRunnerInstance = OrchestratorFixture.instanceOf(agentRunner);
    }

    @Test
    void answerAndNoteAndQuestionRepliesNeverInvokeCoordinatorModel() {
        when(crewInteraction.answerQuestion(QID, "repo-a", "messaging:telegram:42"))
                .thenReturn(new CrewInteraction.Outcome(true, false, "Answered question " + QID + "."));
        when(crewInteraction.sendNote(CID, "skip archived", "messaging:telegram:42"))
                .thenReturn(new CrewInteraction.Outcome(true, false, "Note queued."));
        when(crewInteraction.answerQuestionByMessageRef("telegram", "chat-9", "501", "use staging",
                "messaging:telegram:42"))
                .thenReturn(Optional.of(new CrewInteraction.Outcome(true, false, "Answered question " + QID + ".")));

        assertEquals(TurnOutcome.ANSWERED, orchestrator.answer(
                MessagingMessage.text("telegram", "chat-9", "42", "/answer " + QID + " repo-a"))
                .await().indefinitely());
        assertEquals(TurnOutcome.ANSWERED, orchestrator.answer(
                MessagingMessage.text("telegram", "chat-9", "42", "/note " + CID + " skip archived"))
                .await().indefinitely());
        assertEquals(TurnOutcome.ANSWERED, orchestrator.answer(
                MessagingMessage.text("telegram", "chat-9", "42", "use staging").withReplyTo("501"))
                .await().indefinitely());

        verifyNoInteractions(agentRunner, agentService);
        verify(notifications, times(2)).sendTracked(eq("telegram"), eq("chat-9"), eq("Answered question " + QID + "."), any());
        verify(notifications).sendTracked(eq("telegram"), eq("chat-9"), eq("Note queued."), any());
    }

    @Test
    void plainNonReplyMessageWhileCrewRunsStillReachesCoordinator() {
        when(crewInteraction.answerQuestionByMessageRef(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(agentRunner.reply(anyString(), eq("what is the weather?"))).thenReturn(TurnReply.notice("sunny"));

        TurnOutcome outcome = orchestrator.answer(
                MessagingMessage.text("telegram", "chat-9", "42", "what is the weather?"))
                .await().indefinitely();

        assertEquals(TurnOutcome.ANSWERED, outcome);
        verify(agentRunner).reply(anyString(), eq("what is the weather?"));
    }

    @Test
    void aPlainMessageInACrewThreadAnswersThePendingQuestion() {
        when(crewInteraction.answerOnlyPendingQuestion(CID, "use staging", "messaging:discord:42"))
                .thenReturn(Optional.of(new CrewInteraction.Outcome(true, false, "Answered question " + QID + ".")));

        assertEquals(TurnOutcome.ANSWERED, orchestrator.answer(inCrewThread("use staging")).await().indefinitely());

        verifyNoInteractions(agentRunner, agentService);
        verify(notifications).sendTracked(eq("discord"), eq("thread-3"), eq("Answered question " + QID + "."), any());
    }

    @Test
    void aMessageInACrewThreadReachesTheCoordinatorWhenNoSingleQuestionIsWaiting() {
        when(crewInteraction.answerOnlyPendingQuestion(anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(agentRunner.reply(anyString(), anyString())).thenReturn(TurnReply.notice("the second worker timed out"));

        orchestrator.answer(inCrewThread("why did it fail?")).await().indefinitely();

        verify(agentRunner).reply(anyString(), anyString());
    }

    @Test
    void aReplyToSomethingElseInACrewThreadIsNotTakenAsTheAnswer() {
        when(crewInteraction.answerQuestionByMessageRef(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(agentRunner.reply(anyString(), anyString())).thenReturn(TurnReply.notice("ok"));

        orchestrator.answer(inCrewThread("about that line").withReplyTo("900")).await().indefinitely();

        verify(crewInteraction, never()).answerOnlyPendingQuestion(anyString(), anyString(), anyString());
        verify(agentRunner).reply(anyString(), anyString());
    }

    private static MessagingMessage inCrewThread(String text) {
        return MessagingMessage.text("discord", "chat-9", "42", text).inCrewThread("thread-3", CID, "crew context");
    }

    @Test
    void nonOwnerReplyToQuestionMessageIsIgnoredAndDoesNotReachInteractionOrModel() {
        when(auth.isAuthorized(any())).thenReturn(false);

        TurnOutcome outcome = orchestrator.answer(
                MessagingMessage.text("telegram", "chat-9", "666", "hijack").withReplyTo("501"))
                .await().indefinitely();

        assertEquals(TurnOutcome.IGNORED, outcome);
        verifyNoInteractions(crewInteraction, agentRunner, agentService);
    }
}

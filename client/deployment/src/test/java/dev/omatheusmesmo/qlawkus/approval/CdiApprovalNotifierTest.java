package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import jakarta.enterprise.event.Event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.card.MessageCard;

class CdiApprovalNotifierTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final Instant NOW = Instant.parse("2026-11-20T10:00:00Z");

    private CdiApprovalNotifier notifier;
    private Event<WorkflowResultReadyEvent> results;
    private Event<ApprovalPromptEvent> prompts;
    private Event<ApprovalOutcomeEvent> outcomes;
    private Event<ApprovalBatchPromptEvent> batches;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        notifier = new CdiApprovalNotifier();
        results = mock(Event.class);
        prompts = mock(Event.class);
        outcomes = mock(Event.class);
        notifier.resultEvent = results;
        notifier.promptEvent = prompts;
        notifier.outcomeEvent = outcomes;
        batches = mock(Event.class);
        notifier.batchPromptEvent = batches;
    }

    @Test
    void requestsHeldTogetherAreOfferedAsOneBatchEventLedByTheFirstRequest() {
        ApprovalRequest first = request(ApprovalStatus.PENDING, "telegram", "42");
        ApprovalRequest second = new ApprovalRequest("fedcba9876543210fedcba9876543210", "sendEmail", "{}", "hash2",
                "sendEmail {}", "telegram:42", "telegram", "42", ApprovalStatus.PENDING, NOW, NOW.plusSeconds(60), null,
                null, null);
        MessageCard card = ApprovalCards.batch(List.of(first, second),
                List.of(ApprovalCards.prompt(first), ApprovalCards.prompt(second)), "pt");

        notifier.promptBatch(List.of(first, second), List.of(), card, "pt");

        ArgumentCaptor<ApprovalBatchPromptEvent> event = ArgumentCaptor.forClass(ApprovalBatchPromptEvent.class);
        verify(batches).fireAsync(event.capture());
        assertEquals(ID, event.getValue().leadId());
        assertEquals(2, event.getValue().requests().size());
        assertEquals(card, event.getValue().card());
        assertEquals("pt", event.getValue().language());
        verify(prompts, never()).fireAsync(any());
    }

    @Test
    void aBatchWithNoOriginChatIsDroppedLikeASinglePrompt() {
        ApprovalRequest first = request(ApprovalStatus.PENDING, null, null);

        notifier.promptBatch(List.of(first, first), List.of(), ApprovalCards.prompt(first), null);

        verify(batches, never()).fireAsync(any());
    }

    @Test
    void aRequestWaitingForTheOwnerIsOfferedAsAnApprovalCardNotAsPlainText() {
        ApprovalRequest pending = request(ApprovalStatus.PENDING, "telegram", "42");
        MessageCard card = ApprovalCards.prompt(pending);

        notifier.prompt(pending, card);

        ArgumentCaptor<ApprovalPromptEvent> prompt = ArgumentCaptor.forClass(ApprovalPromptEvent.class);
        verify(prompts).fireAsync(prompt.capture());
        assertEquals(new ApprovalPromptEvent("telegram", "42", ID, card), prompt.getValue());
        verify(results, never()).fireAsync(any());
    }

    @Test
    void aCrewWorkersPromptNamesItsCrewSoTheChannelCanShowItWhereThatCrewLives() {
        ApprovalRequest pending = new ApprovalRequest(ID, "sendEmail", "{}", "hash", "sendEmail {}",
                "qlawkus-crew-4f2c9a1e0b7d4c3e-changelog", "discord", "42", ApprovalStatus.PENDING, NOW,
                NOW.plusSeconds(60), NOW, null, null);
        MessageCard card = ApprovalCards.prompt(pending);

        notifier.prompt(pending, card);

        ArgumentCaptor<ApprovalPromptEvent> prompt = ArgumentCaptor.forClass(ApprovalPromptEvent.class);
        verify(prompts).fireAsync(prompt.capture());
        assertEquals(Optional.of("4f2c9a1e0b7d4c3e"), prompt.getValue().crewId());
    }

    @Test
    void aPromptRaisedInAThreadNamesTheThreadAndKeepsTheParentChat() {
        ApprovalRequest pending = new ApprovalRequest(ID, "sendEmail", "{}", "hash", "sendEmail {}", "discord:42",
                "discord", "42", "777", ApprovalStatus.PENDING, NOW, NOW.plusSeconds(60), null, null, null);

        notifier.prompt(pending, ApprovalCards.prompt(pending));

        ArgumentCaptor<ApprovalPromptEvent> prompt = ArgumentCaptor.forClass(ApprovalPromptEvent.class);
        verify(prompts).fireAsync(prompt.capture());
        assertEquals("42", prompt.getValue().chatId());
        assertEquals("777", prompt.getValue().threadId());
    }

    @Test
    void aNoticeAboutARequestRaisedInAThreadIsSentToThatThread() {
        ApprovalRequest settled = new ApprovalRequest(ID, "sendEmail", "{}", "hash", "sendEmail {}", "discord:42",
                "discord", "42", "777", ApprovalStatus.DENIED, NOW, NOW.plusSeconds(60), NOW, "owner", null);

        notifier.notifyOrigin(settled, "Denied.");

        ArgumentCaptor<WorkflowResultReadyEvent> notice = ArgumentCaptor.forClass(WorkflowResultReadyEvent.class);
        verify(results).fireAsync(notice.capture());
        assertEquals("777", notice.getValue().threadId());
    }

    @Test
    void anOwnerTurnsPromptNamesNoCrew() {
        ApprovalRequest pending = request(ApprovalStatus.PENDING, "telegram", "42");

        notifier.prompt(pending, ApprovalCards.prompt(pending));

        ArgumentCaptor<ApprovalPromptEvent> prompt = ArgumentCaptor.forClass(ApprovalPromptEvent.class);
        verify(prompts).fireAsync(prompt.capture());
        assertEquals(Optional.empty(), prompt.getValue().crewId());
    }

    @Test
    void aSettledRequestNoticeIsPlainTextWithNoButtons() {
        notifier.notifyOrigin(request(ApprovalStatus.EXPIRED, "telegram", "42"), "It expired");

        verify(results).fireAsync(any(WorkflowResultReadyEvent.class));
        verify(prompts, never()).fireAsync(any());
    }

    @Test
    void aRequestWithNoChatToAnswerNotifiesNobody() {
        ApprovalRequest pending = request(ApprovalStatus.PENDING, null, null);
        notifier.prompt(pending, ApprovalCards.prompt(pending));

        verify(results, never()).fireAsync(any());
        verify(prompts, never()).fireAsync(any());
    }

    @Test
    void theOutcomeOfAnOwnerActionIsAnnouncedInTheChatAndNeverResumesTheModel() {
        ApprovalRequest executed = new ApprovalRequest(ID, OwnerAction.PREFIX + "permissions", "{}", "hash",
                "Permission change", null, "telegram", "42", ApprovalStatus.EXECUTED, NOW, NOW.plusSeconds(60), NOW,
                "owner", "calendar delete is now ask");

        notifier.decided(executed);

        ArgumentCaptor<WorkflowResultReadyEvent> text = ArgumentCaptor.forClass(WorkflowResultReadyEvent.class);
        verify(results).fireAsync(text.capture());
        assertEquals("telegram", text.getValue().providerId());
        assertTrue(text.getValue().response().contains("calendar delete is now ask"));
        verify(outcomes, never()).fireAsync(any());
    }

    @Test
    void theOutcomeOfAToolCallStillResumesTheModel() {
        notifier.decided(request(ApprovalStatus.EXECUTED, "telegram", "42"));

        verify(outcomes).fireAsync(any(ApprovalOutcomeEvent.class));
        verify(results, never()).fireAsync(any());
    }

    private static ApprovalRequest request(ApprovalStatus status, String provider, String chat) {
        return new ApprovalRequest(ID, "sendEmail", "{}", "hash", "sendEmail {}", "telegram:42", provider, chat,
                status, NOW, NOW.plusSeconds(60), NOW, null, null);
    }
}

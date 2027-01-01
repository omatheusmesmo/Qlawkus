package dev.omatheusmesmo.qlawkus.messaging.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;

class ApprovalCommandsTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";

    @Test
    void onlyTheApproveAndDenyCommandsWithAnIdAreRecognised() {
        assertTrue(ApprovalCommands.isCommand("/approve " + ID));
        assertTrue(ApprovalCommands.isCommand("  /deny " + ID + "  "));
        assertFalse(ApprovalCommands.isCommand("/approved " + ID));
        assertFalse(ApprovalCommands.isCommand("please approve " + ID));
        assertFalse(ApprovalCommands.isCommand("/verbose"));
    }

    @Test
    void aSenderOutsideTheAllowlistGetsNoDecisionAtAll() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        ApprovalCommands commands = new ApprovalCommands(approvals);

        String reply = commands.handle(message("/approve " + ID), message -> false);

        assertEquals("Not authorized.", reply);
        verifyNoInteractions(approvals);
    }

    @Test
    void anAllowlistedOwnerApprovesAndTheDecisionIsAttributedToTheSender() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.approve(ID, "messaging:telegram:42"))
                .thenReturn(new ApprovalService.Decision(true, null, "Approval accepted."));
        ApprovalCommands commands = new ApprovalCommands(approvals);

        String reply = commands.handle(message("/approve " + ID), message -> true);

        verify(approvals).approve(ID, "messaging:telegram:42");
        assertTrue(reply.contains(ID));
    }

    @Test
    void anOldApproveCommandStillUsesApproveAndNeverAReviewAction() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.approve(ID, "messaging:telegram:42"))
                .thenReturn(new ApprovalService.Decision(false, null,
                        "Approval request is already needs_review; nothing was run."));
        ApprovalCommands commands = new ApprovalCommands(approvals);

        String reply = commands.handle(message("/approve " + ID), message -> true);

        verify(approvals).approve(ID, "messaging:telegram:42");
        Mockito.verify(approvals, Mockito.never()).close(anyString(), anyString());
        Mockito.verify(approvals, Mockito.never()).runAgain(anyString(), anyString());
        assertTrue(reply.contains("needs_review"));
    }

    @Test
    void aDenyDecisionUsesTheDenyPath() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.deny(ID, "messaging:telegram:42"))
                .thenReturn(new ApprovalService.Decision(true, null, "Denied."));
        ApprovalCommands commands = new ApprovalCommands(approvals);

        commands.handle(message("/deny " + ID), message -> true);

        verify(approvals).deny(ID, "messaging:telegram:42");
    }

    @Test
    void aMalformedIdIsRejectedBeforeReachingTheService() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        ApprovalCommands commands = new ApprovalCommands(approvals);

        String reply = commands.handle(message("/approve ../../etc"), message -> true);

        assertTrue(reply.startsWith("Usage"));
        verifyNoInteractions(approvals);
    }

    @Test
    void aRefusedDecisionIsReportedAsItIs() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.approve(anyString(), anyString()))
                .thenReturn(new ApprovalService.Decision(false, null, "Request is already denied."));
        ApprovalCommands commands = new ApprovalCommands(approvals);

        assertEquals("Request is already denied.", commands.handle(message("/approve " + ID), message -> true));
    }

    private static final String ID2 = "fedcba9876543210fedcba9876543210";
    private static final String ID3 = "00112233445566778899aabbccddeeff";

    private static ApprovalService.Decision accepted() {
        return new ApprovalService.Decision(true, null, "Approval accepted.");
    }

    @Test
    void severalIdsAreEachDecidedOnTheirOwnAndAnsweredWithOneLine() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.approve(anyString(), anyString())).thenReturn(accepted());
        ApprovalCommands commands = new ApprovalCommands(approvals);

        String reply = commands.handle(message("/approve " + ID + " " + ID2 + " " + ID3), message -> true);

        verify(approvals).approve(ID, "messaging:telegram:42");
        verify(approvals).approve(ID2, "messaging:telegram:42");
        verify(approvals).approve(ID3, "messaging:telegram:42");
        assertEquals("Approved 3 requests.", reply);
    }

    @Test
    void aDecisionTheServiceRefusesIsReportedAndTheOthersStillRun() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.approve(ID, "messaging:telegram:42")).thenReturn(accepted());
        when(approvals.approve(ID2, "messaging:telegram:42"))
                .thenReturn(new ApprovalService.Decision(false, null, "Request is already denied."));
        ApprovalCommands commands = new ApprovalCommands(approvals);

        String reply = commands.handle(message("/approve " + ID + " " + ID2), message -> true);

        assertTrue(reply.startsWith("Approved 1 of 2 requests."), reply);
        assertTrue(reply.contains("Request is already denied."), reply);
    }

    @Test
    void aBatchCommandDecidesEveryRequestOfTheGroupTheCardWasSentFor() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.denyBatch(List.of(ID, ID2), "messaging:telegram:42"))
                .thenReturn(List.of(accepted(), accepted()));
        ApprovalBatches batches = new ApprovalBatches();
        batches.register(ID, List.of(ID, ID2));
        ApprovalCommands commands = new ApprovalCommands(approvals, batches);

        String reply = commands.handle(message("/deny batch " + ID), message -> true);

        verify(approvals).denyBatch(List.of(ID, ID2), "messaging:telegram:42");
        assertEquals("Denied 2 requests.", reply);
    }

    @Test
    void aBatchTheAgentNoLongerRemembersPointsTheOwnerToTheIndividualCommands() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        ApprovalCommands commands = new ApprovalCommands(approvals, new ApprovalBatches());

        String reply = commands.handle(message("/approve batch " + ID), message -> true);

        assertTrue(reply.contains("/approve <id>"), reply);
        verifyNoInteractions(approvals);
    }

    @Test
    void aBatchCommandFromASenderOutsideTheAllowlistDecidesNothing() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        ApprovalBatches batches = new ApprovalBatches();
        batches.register(ID, List.of(ID, ID2));
        ApprovalCommands commands = new ApprovalCommands(approvals, batches);

        assertEquals("Not authorized.", commands.handle(message("/approve batch " + ID), message -> false));
        verifyNoInteractions(approvals);
    }

    @Test
    void aListWithOneBadIdOrTooManyIdsDecidesNothing() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        ApprovalCommands commands = new ApprovalCommands(approvals);
        String tooMany = ("/approve " + (ID + " ").repeat(ApprovalCommands.MAX_IDS + 1)).strip();

        assertTrue(commands.handle(message("/approve " + ID + " nope"), message -> true).startsWith("Usage"));
        assertTrue(commands.handle(message(tooMany), message -> true).startsWith("Usage"));
        verifyNoInteractions(approvals);
    }

    @Test
    void theSameIdTwiceIsDecidedOnce() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.approve(anyString(), anyString())).thenReturn(accepted());
        ApprovalCommands commands = new ApprovalCommands(approvals);

        commands.handle(message("/approve " + ID + " " + ID), message -> true);

        verify(approvals, Mockito.times(1)).approve(ID, "messaging:telegram:42");
    }

    private static MessagingMessage message(String text) {
        return MessagingMessage.text("telegram", "7", "42", text);
    }

    @Test
    void aVeryLongMessageIsReadWithoutRunningOutOfStack() {
        assertTrue(ApprovalCommands.isCommand("/approve" + " x".repeat(100_000)));
    }
}

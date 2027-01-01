package dev.omatheusmesmo.qlawkus.messaging.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;

class ApprovalCommandsTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final String ID2 = "fedcba9876543210fedcba9876543210";
    private static final String ID3 = "00112233445566778899aabbccddeeff";

    private final PermissionService permissions = Mockito.mock(PermissionService.class);

    @Test
    void onlyTheApproveAndDenyCommandsWithAnIdAreRecognised() {
        assertTrue(ApprovalCommands.isCommand("/approve " + ID));
        assertTrue(ApprovalCommands.isCommand("  /deny " + ID + "  "));
        assertTrue(ApprovalCommands.isCommand("/approve " + ID + " grant"));
        assertFalse(ApprovalCommands.isCommand("/approved " + ID));
        assertFalse(ApprovalCommands.isCommand("please approve " + ID));
        assertFalse(ApprovalCommands.isCommand("/verbose"));
    }

    @Test
    void aSenderOutsideTheAllowlistGetsNoDecisionAtAll() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);

        String reply = commands.handle(message("/approve " + ID), message -> false);

        assertEquals("Not authorized.", reply);
        verifyNoInteractions(approvals);
    }

    @Test
    void anAllowlistedOwnerApprovesAndTheDecisionIsAttributedToTheSender() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.approve(ID, "messaging:telegram:42"))
                .thenReturn(new ApprovalService.Decision(true, null, "Approval accepted."));
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);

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
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);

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
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);

        commands.handle(message("/deny " + ID), message -> true);

        verify(approvals).deny(ID, "messaging:telegram:42");
    }

    @Test
    void aMalformedIdIsRejectedBeforeReachingTheService() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);

        String reply = commands.handle(message("/approve ../../etc"), message -> true);

        assertTrue(reply.startsWith("Usage"));
        verifyNoInteractions(approvals);
    }

    @Test
    void aRefusedDecisionIsReportedAsItIs() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.approve(anyString(), anyString()))
                .thenReturn(new ApprovalService.Decision(false, null, "Request is already denied."));
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);

        assertEquals("Request is already denied.", commands.handle(message("/approve " + ID), message -> true));
    }

    private static ApprovalService.Decision accepted() {
        return new ApprovalService.Decision(true, null, "Approval accepted.");
    }

    @Test
    void severalIdsAreEachDecidedOnTheirOwnAndAnsweredWithOneLine() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.approve(anyString(), anyString())).thenReturn(accepted());
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);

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
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);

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
        ApprovalCommands commands = new ApprovalCommands(approvals, batches, permissions);

        String reply = commands.handle(message("/deny batch " + ID), message -> true);

        verify(approvals).denyBatch(List.of(ID, ID2), "messaging:telegram:42");
        assertEquals("Denied 2 requests.", reply);
    }

    @Test
    void aBatchTheAgentNoLongerRemembersPointsTheOwnerToTheIndividualCommands() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        ApprovalCommands commands = new ApprovalCommands(approvals, new ApprovalBatches(), permissions);

        String reply = commands.handle(message("/approve batch " + ID), message -> true);

        assertTrue(reply.contains("/approve <id>"), reply);
        verifyNoInteractions(approvals);
    }

    @Test
    void aBatchCommandFromASenderOutsideTheAllowlistDecidesNothing() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        ApprovalBatches batches = new ApprovalBatches();
        batches.register(ID, List.of(ID, ID2));
        ApprovalCommands commands = new ApprovalCommands(approvals, batches, permissions);

        assertEquals("Not authorized.", commands.handle(message("/approve batch " + ID), message -> false));
        verifyNoInteractions(approvals);
    }

    @Test
    void aListWithOneBadIdOrTooManyIdsDecidesNothing() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);
        String tooMany = ("/approve " + (ID + " ").repeat(ApprovalCommands.MAX_IDS + 1)).strip();

        assertTrue(commands.handle(message("/approve " + ID + " nope"), message -> true).startsWith("Usage"));
        assertTrue(commands.handle(message(tooMany), message -> true).startsWith("Usage"));
        verifyNoInteractions(approvals);
    }

    @Test
    void theSameIdTwiceIsDecidedOnce() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.approve(anyString(), anyString())).thenReturn(accepted());
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);

        commands.handle(message("/approve " + ID + " " + ID), message -> true);

        verify(approvals, Mockito.times(1)).approve(ID, "messaging:telegram:42");
    }

    @Test
    void anApproveCommandThatGrantsApprovesTheRequestAndCreatesTheGrant() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.approve(ID, "messaging:telegram:42")).thenReturn(new ApprovalService.Decision(true,
                pending(), "Approval accepted."));
        when(permissions.grant("sendEmail", "telegram:42", PermissionService.Actor.chat("telegram", "42"), ID))
                .thenReturn(new PermissionService.Outcome(PermissionService.Status.APPLIED,
                        "Calls of sendEmail in this conversation run without asking until 2026-11-20T11:00:00Z.",
                        null));
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);

        String reply = commands.handle(message("/approve " + ID + " grant"), message -> true);

        verify(approvals).approve(ID, "messaging:telegram:42");
        verify(permissions).grant("sendEmail", "telegram:42", PermissionService.Actor.chat("telegram", "42"), ID);
        assertTrue(reply.startsWith("Approved request " + ID + "."), reply);
        assertTrue(reply.contains("run without asking"), reply);
    }

    @Test
    void aRefusedDecisionCreatesNoGrant() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.approve(ID, "messaging:telegram:42")).thenReturn(new ApprovalService.Decision(false, null,
                "Approval request is already denied; nothing was run."));
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);

        String reply = commands.handle(message("/approve " + ID + " grant"), message -> true);

        verifyNoInteractions(permissions);
        assertEquals("Approval request is already denied; nothing was run.", reply);
    }

    @Test
    void aGrantTheServiceRefusesIsReportedAfterTheApproval() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        when(approvals.approve(ID, "messaging:telegram:42")).thenReturn(new ApprovalService.Decision(true,
                pending(), "Approval accepted."));
        when(permissions.grant("sendEmail", "telegram:42", PermissionService.Actor.chat("telegram", "42"), ID))
                .thenReturn(new PermissionService.Outcome(PermissionService.Status.REJECTED,
                        "temporary grants are off (qlawkus.approval.grant-duration is 0)", null));
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);

        String reply = commands.handle(message("/approve " + ID + " grant"), message -> true);

        assertTrue(reply.startsWith("Approved request " + ID + "."), reply);
        assertTrue(reply.contains("temporary grants are off"), reply);
    }

    @Test
    void onlyAnApproveCommandForOneRequestCanGrant() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);

        assertTrue(commands.handle(message("/deny " + ID + " grant"), message -> true).startsWith("Usage"));
        assertTrue(commands.handle(message("/approve batch " + ID + " grant"), message -> true).startsWith("Usage"));
        assertTrue(commands.handle(message("/approve " + ID + " " + ID2 + " grant"), message -> true)
                .startsWith("Usage"));
        assertTrue(commands.handle(message("/approve " + ID + " grant extra"), message -> true).startsWith("Usage"));
        assertTrue(commands.handle(message("/approve nope grant"), message -> true).startsWith("Usage"));
        verifyNoInteractions(approvals, permissions);
    }

    @Test
    void aGrantCommandFromASenderOutsideTheAllowlistDecidesNothing() {
        ApprovalService approvals = Mockito.mock(ApprovalService.class);
        ApprovalCommands commands = new ApprovalCommands(approvals, permissions);

        assertEquals("Not authorized.", commands.handle(message("/approve " + ID + " grant"), message -> false));
        verifyNoInteractions(approvals, permissions);
    }

    private static ApprovalRequest pending() {
        Instant now = Instant.parse("2026-11-20T10:00:00Z");
        return new ApprovalRequest(ID, "sendEmail", "{}", "hash", "sendEmail {}", "telegram:42", "telegram", "42",
                ApprovalStatus.PENDING, now, now.plusSeconds(60), null, null, null);
    }

    private static MessagingMessage message(String text) {
        return MessagingMessage.text("telegram", "7", "42", text);
    }

    @Test
    void aVeryLongMessageIsReadWithoutRunningOutOfStack() {
        assertTrue(ApprovalCommands.isCommand("/approve" + " x".repeat(100_000)));
    }
}

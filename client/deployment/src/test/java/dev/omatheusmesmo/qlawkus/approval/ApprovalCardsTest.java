package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;

class ApprovalCardsTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final Instant NOW = Instant.parse("2026-11-20T10:00:00Z");

    @Test
    void aGatedToolPromptIsAnApprovalCardWithTwoDecisionActions() {
        MessageCard card = ApprovalCards.prompt(request("sendEmail", "send mail to a@b.c"));

        assertEquals(CardKind.APPROVAL, card.kind());
        assertEquals(CardState.NEEDS_YOU, card.state());
        assertEquals("Approval needed", card.title());
        assertEquals(new UntrustedText("Run sendEmail"), card.lines().get(0));
        assertEquals("Expires in 1 min", card.lines().get(1).value());
        assertEquals("Request " + ID, card.footer().orElseThrow());
        assertEquals(2, card.actions().size());
        assertEquals("qa:approve:" + ID, card.actions().get(0).payload());
        assertEquals("/approve " + ID, card.actions().get(0).command());
        assertEquals(CardTone.POSITIVE, card.actions().get(0).tone());
        assertEquals("qa:deny:" + ID, card.actions().get(1).payload());
        assertEquals("/deny " + ID, card.actions().get(1).command());
        assertEquals(CardTone.NEGATIVE, card.actions().get(1).tone());
    }

    @Test
    void anOwnerActionPromptDoesNotNameATool() {
        MessageCard card = ApprovalCards.prompt(request(OwnerAction.PREFIX + "permissions", "allow calendar delete"));

        assertTrue(card.fields().stream().noneMatch(field -> "Tool".equals(field.label())));
        assertEquals("allow calendar delete", card.lines().get(0).value());
        assertEquals(2, card.actions().size());
    }

    @Test
    void theButtonPayloadsAreTheSameAsTheCallbackProtocolWithoutChangingTheirShape() {
        assertEquals("qa:approve:" + ID, ApprovalCards.approvePayload(ID));
        assertEquals("qa:deny:" + ID, ApprovalCards.denyPayload(ID));
    }

    @Test
    void aGrantablePromptOffersAThirdActionThatApprovesTheCallAndGrantsItsTool() {
        MessageCard card = ApprovalCards.prompt(request("sendEmail", "send mail to a@b.c"), Optional.empty(), "",
                null, Optional.of(Duration.ofHours(1)));

        assertEquals(3, card.actions().size());
        CardAction grant = card.actions().get(2);
        assertEquals("Allow for 1 h", grant.label());
        assertEquals("qa:grant:" + ID, grant.payload());
        assertEquals("/approve " + ID + " grant", grant.command());
        assertEquals(CardTone.NEUTRAL, grant.tone());
    }

    @Test
    void aPortugueseGrantablePromptNamesTheGrantInPortugueseAndKeepsItsCommand() {
        MessageCard card = ApprovalCards.prompt(request("sendEmail", "send mail to a@b.c"), Optional.empty(), "",
                "pt-BR", Optional.of(Duration.ofMinutes(90)));

        assertEquals("Permitir por 90 min", card.actions().get(2).label());
        assertEquals("/approve " + ID + " grant", card.actions().get(2).command());
    }

    @Test
    void aPromptThatCannotBeGrantedKeepsTwoActions() {
        MessageCard card = ApprovalCards.prompt(request("sendEmail", "send mail to a@b.c"), Optional.empty(), "",
                null, Optional.empty());

        assertEquals(2, card.actions().size());
    }

    @Test
    void theGrantPayloadFitsTelegramsSixtyFourByteLimit() {
        assertTrue(ApprovalCards.grantPayload(ID).getBytes(StandardCharsets.UTF_8).length <= 64);
    }

    @Test
    void aDecidedCardKeepsWhatWasAskedDropsTheButtonsAndTheExpiryAndSaysWhatHappened() {
        ApprovalRequest pending = request("sendEmail", "send mail to a@b.c");
        MessageCard prompt = ApprovalCards.prompt(pending);

        MessageCard denied = ApprovalCards.settled(prompt,
                pending.settle(ApprovalStatus.DENIED, "a summary from the tool"));

        assertEquals(CardKind.APPROVAL, denied.kind());
        assertEquals(CardState.DONE, denied.state());
        assertEquals(prompt.title(), denied.title());
        assertEquals(prompt.lines().get(0), denied.lines().get(0));
        assertEquals("Denied, so nothing ran.", denied.lines().get(1).value());
        assertEquals(2, denied.lines().size(), "the expiry line no longer applies");
        assertEquals(prompt.footer(), denied.footer());
        assertTrue(denied.actions().isEmpty(), "a decided request offers no buttons");
    }

    @Test
    void eachStateHasItsOwnMarkAndLine() {
        ApprovalRequest pending = request("sendEmail", "send mail to a@b.c");
        MessageCard prompt = ApprovalCards.prompt(pending);

        assertSettled(prompt, pending, ApprovalStatus.EXECUTING, CardState.WORKING, "Approved, running now.");
        assertSettled(prompt, pending, ApprovalStatus.EXECUTED, CardState.DONE, "Approved and done.");
        assertSettled(prompt, pending, ApprovalStatus.FAILED, CardState.FAILED, "Did not complete.");
        assertSettled(prompt, pending, ApprovalStatus.EXPIRED, CardState.FAILED,
                "Expired without a decision, so nothing ran.");
        assertSettled(prompt, pending, ApprovalStatus.NEEDS_REVIEW, CardState.NEEDS_YOU,
                "Interrupted by a restart; check whether it ran.");
        assertSettled(prompt, pending, ApprovalStatus.CLOSED, CardState.DONE,
                "Review closed; the call was not run again.");
    }

    private static void assertSettled(MessageCard prompt, ApprovalRequest pending, ApprovalStatus status,
            CardState state, String line) {
        MessageCard card = ApprovalCards.settled(prompt, pending.settle(status, "a summary from the tool"));
        assertEquals(state, card.state(), status.name());
        assertEquals(line, card.lines().get(card.lines().size() - 1).value(), status.name());
    }

    private static ApprovalRequest request(String toolName, String preview) {
        return new ApprovalRequest(ID, toolName, "{}", "hash", preview, "telegram:42", "telegram", "42",
                ApprovalStatus.PENDING, NOW, NOW.plusSeconds(60), NOW, null, null);
    }
}

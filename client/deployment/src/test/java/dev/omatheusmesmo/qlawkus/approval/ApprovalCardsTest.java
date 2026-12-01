package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class ApprovalCardsTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final Instant NOW = Instant.parse("2026-11-20T10:00:00Z");

    @Test
    void aGatedToolPromptIsAnApprovalCardWithItsDetailsAndTwoDecisionActions() {
        MessageCard card = ApprovalCards.prompt(request("sendEmail", "send mail to a@b.c"));

        assertEquals(CardKind.APPROVAL, card.kind());
        assertEquals(CardState.NEEDS_YOU, card.state());
        assertEquals("Approval needed", card.title());
        assertEquals("Tool", card.fields().get(0).label());
        assertEquals(new OwnedText("sendEmail"), card.fields().get(0).value());
        assertEquals("Preview", card.fields().get(1).label());
        assertInstanceOf(UntrustedText.class, card.fields().get(1).value());
        assertEquals("send mail to a@b.c", card.fields().get(1).value().value());
        assertEquals("Expires", card.fields().get(2).label());
        assertEquals(NOW.plusSeconds(60).toString(), card.fields().get(2).value().value());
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
        assertEquals(2, card.actions().size());
    }

    @Test
    void theButtonPayloadsAreTheSameAsTheCallbackProtocolWithoutChangingTheirShape() {
        assertEquals("qa:approve:" + ID, ApprovalCards.approvePayload(ID));
        assertEquals("qa:deny:" + ID, ApprovalCards.denyPayload(ID));
    }

    private static ApprovalRequest request(String toolName, String preview) {
        return new ApprovalRequest(ID, toolName, "{}", "hash", preview, "telegram:42", "telegram", "42",
                ApprovalStatus.PENDING, NOW, NOW.plusSeconds(60), NOW, null, null);
    }
}

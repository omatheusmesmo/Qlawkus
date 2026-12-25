package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;

class ReadableApprovalCardTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final Instant NOW = Instant.parse("2026-11-20T10:00:00.519020151Z");
    private static final String RAW = "{\"currentTitle\":\"Call teste Meet\",\"eventId\":\"4opf18n0m0ru7g8sqfrh1b1ugk\"}";

    @Test
    void aDescribedCallNamesItsEffectInTheTitleAndItsButtons() {
        ApprovalEffect effect = new ApprovalEffect("Approve deleting an event?",
                "Delete the event \"Call teste Meet\"", "Delete", "Keep");

        MessageCard card = ApprovalCards.prompt(request("deleteEvent", Duration.ofHours(24)), Optional.of(effect),
                "Asked in chat. Held by your permission settings.");

        assertEquals("Approve deleting an event?", card.title());
        assertEquals("Delete the event \"Call teste Meet\"", card.lines().get(0).value());
        assertInstanceOf(UntrustedText.class, card.lines().get(0));
        assertEquals("Asked in chat. Held by your permission settings.", card.lines().get(1).value());
        assertEquals("Delete", card.actions().get(0).label());
        assertEquals("Keep", card.actions().get(1).label());
    }

    @Test
    void theButtonPayloadsAndTypedCommandsAreTheSameWhateverTheLabelsSay() {
        ApprovalEffect effect = new ApprovalEffect("Approve sending an email?", "Send an email to a@b.c", "Send",
                "Don't send");

        MessageCard card = ApprovalCards.prompt(request("sendEmail", Duration.ofHours(24)), Optional.of(effect), "");

        assertEquals("qa:approve:" + ID, card.actions().get(0).payload());
        assertEquals("/approve " + ID, card.actions().get(0).command());
        assertEquals("qa:deny:" + ID, card.actions().get(1).payload());
        assertEquals("/deny " + ID, card.actions().get(1).command());
    }

    @Test
    void aCallWithNoSummaryReadsRunToolAndNeverShowsItsArgumentsAsTheHeadline() {
        MessageCard card = ApprovalCards.prompt(request("deleteEvent", Duration.ofHours(24)), Optional.empty(),
                "Asked in chat.");

        assertEquals("Approval needed", card.title());
        assertEquals("Run deleteEvent", card.lines().get(0).value());
        assertEquals("Approve", card.actions().get(0).label());
        assertEquals("Deny", card.actions().get(1).label());
        String visible = visibleText(card);
        assertFalse(visible.contains("{"), visible);
        assertFalse(visible.contains("eventId"), visible);
        assertFalse(visible.contains("Call teste Meet"), visible);
    }

    @Test
    void theExpiryReadsRelativeAndNeverAsATimestamp() {
        assertEquals("Expires in 24 h", expiryLine(Duration.ofHours(24)));
        assertEquals("Expires in 90 min", expiryLine(Duration.ofMinutes(90)));
        assertEquals("Expires in 30 min", expiryLine(Duration.ofMinutes(30)));
        assertEquals("Expires in less than a minute", expiryLine(Duration.ofSeconds(20)));
        assertEquals("Expires in 3 days", expiryLine(Duration.ofDays(3)));

        String visible = visibleText(ApprovalCards.prompt(request("deleteEvent", Duration.ofHours(24)),
                Optional.empty(), "Asked in chat."));
        assertFalse(visible.contains("2026"), visible);
        assertFalse(visible.contains("519020151"), visible);
    }

    @Test
    void theRequestIdShowsOnceInTheVisibleCardAndNotInAnyButtonLabel() {
        ApprovalEffect effect = new ApprovalEffect("Approve deleting an event?", "Delete the event", "Delete",
                "Keep");

        MessageCard card = ApprovalCards.prompt(request("deleteEvent", Duration.ofHours(24)), Optional.of(effect),
                "Asked in chat.");

        String visible = visibleText(card);
        assertEquals(1, occurrences(visible, ID), visible);
        assertTrue(card.footer().orElseThrow().contains(ID));
        card.actions().forEach(action -> assertFalse(action.label().contains(ID)));
    }

    @Test
    void aBlankContextLeavesOutItsLine() {
        MessageCard card = ApprovalCards.prompt(request("deleteEvent", Duration.ofHours(24)), Optional.empty(), "");

        assertEquals(2, card.lines().size());
        assertTrue(card.lines().get(1).value().startsWith("Expires in"));
    }

    private static String expiryLine(Duration lifetime) {
        MessageCard card = ApprovalCards.prompt(request("deleteEvent", lifetime), Optional.empty(), "");
        return card.lines().get(card.lines().size() - 1).value();
    }

    private static String visibleText(MessageCard card) {
        List<String> parts = new ArrayList<>();
        parts.add(card.title());
        card.lines().forEach(line -> parts.add(line.value()));
        card.fields().forEach(field -> parts.add(field.label() + " " + field.value().value()));
        card.footer().ifPresent(parts::add);
        card.actions().forEach(action -> parts.add(action.label()));
        return String.join("\n", parts);
    }

    private static int occurrences(String text, String part) {
        int found = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1)) {
            found++;
        }
        return found;
    }

    private static ApprovalRequest request(String toolName, Duration lifetime) {
        return new ApprovalRequest(ID, toolName, RAW, "hash", toolName + " " + RAW, "telegram:42", "telegram", "42",
                ApprovalStatus.PENDING, NOW, NOW.plus(lifetime), null, null, null);
    }
}

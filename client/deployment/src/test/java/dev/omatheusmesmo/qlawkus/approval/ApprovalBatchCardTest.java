package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;

/** Several requests held in one turn are offered as one card that decides all of them. */
class ApprovalBatchCardTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private static String id(int n) {
        return String.format("%032x", n);
    }

    private static ApprovalRequest request(int n, ApprovalStatus status) {
        return new ApprovalRequest(id(n), "deleteEvent", "{}", "hash" + n, "preview", "telegram:42", "telegram", "42",
                status, NOW, NOW.plus(Duration.ofHours(24)), null, null, null);
    }

    private static List<ApprovalRequest> requests(ApprovalStatus status, int count) {
        return IntStream.rangeClosed(1, count).mapToObj(n -> request(n, status)).toList();
    }

    private static List<MessageCard> prompts(List<ApprovalRequest> requests) {
        return requests.stream().map(request -> ApprovalCards.prompt(request,
                Optional.of(ApprovalEffect.of("Approve deleting an event?",
                        "Delete the event \"Meeting " + request.id().charAt(31) + "\"")),
                "Asked in chat. Held by your approval settings.")).toList();
    }

    @Test
    void fiveRequestsBecomeOneCardWithOneLinePerItemAndTwoButtons() {
        List<ApprovalRequest> pending = requests(ApprovalStatus.PENDING, 5);

        MessageCard card = ApprovalCards.batch(pending, prompts(pending), null);

        assertEquals("Approve 5 actions?", card.title());
        assertEquals(CardState.NEEDS_YOU, card.state());
        assertEquals(5, card.fields().size());
        assertEquals("Delete the event \"Meeting 1\"", card.fields().get(0).value().value());
        assertTrue(card.fields().get(0).value() instanceof UntrustedText);
        assertEquals(2, card.actions().size());
        assertEquals("Approve all", card.actions().get(0).label());
        assertEquals("Deny all", card.actions().get(1).label());
        assertEquals(CardTone.POSITIVE, card.actions().get(0).tone());
        assertEquals(CardTone.NEGATIVE, card.actions().get(1).tone());
        assertEquals("qa:approveall:" + id(1), card.actions().get(0).payload());
        assertEquals("qa:denyall:" + id(1), card.actions().get(1).payload());
        assertEquals("/approve " + id(1) + " " + id(2) + " " + id(3) + " " + id(4) + " " + id(5),
                card.actions().get(0).command());
        assertEquals("/deny " + id(1) + " " + id(2) + " " + id(3) + " " + id(4) + " " + id(5),
                card.actions().get(1).command());
    }

    @Test
    void theButtonPayloadsFitTelegramsSixtyFourBytes() {
        assertTrue(ApprovalCards.approveAllPayload(id(1)).getBytes().length <= 64);
        assertTrue(ApprovalCards.denyAllPayload(id(1)).getBytes().length <= 64);
    }

    @Test
    void thePortugueseCardKeepsThePayloadsAndCommandsAndTranslatesTheWords() {
        List<ApprovalRequest> pending = requests(ApprovalStatus.PENDING, 3);

        MessageCard card = ApprovalCards.batch(pending, prompts(pending), "pt");

        assertEquals("Aprovar 3 ações?", card.title());
        assertEquals("Aprovar tudo", card.actions().get(0).label());
        assertEquals("Negar tudo", card.actions().get(1).label());
        assertEquals("qa:approveall:" + id(1), card.actions().get(0).payload());
        assertTrue(card.actions().get(0).command().startsWith("/approve "));
    }

    @Test
    void aSharedContextLineIsKeptAndTheExpiryIsTheEarliestOne() {
        List<ApprovalRequest> pending = requests(ApprovalStatus.PENDING, 2);

        MessageCard card = ApprovalCards.batch(pending, prompts(pending), null);

        assertEquals("Asked in chat. Held by your approval settings.", card.lines().get(0).value());
        assertEquals("Expires in 24 h", card.lines().get(1).value());
    }

    @Test
    void differingContextsAreDroppedRatherThanShownAsOne() {
        List<ApprovalRequest> pending = requests(ApprovalStatus.PENDING, 2);
        List<MessageCard> prompts = List.of(
                ApprovalCards.prompt(pending.get(0), Optional.empty(), "Asked in chat. Held by your approval settings."),
                ApprovalCards.prompt(pending.get(1), Optional.empty(),
                        "Asked by the heartbeat. Held because nobody is watching."));

        MessageCard card = ApprovalCards.batch(pending, prompts, null);

        assertEquals(1, card.lines().size());
        assertTrue(card.lines().get(0).value().startsWith("Expires in"));
    }

    @Test
    void eachItemShowsItsOwnOutcomeAndTheButtonsStayWhileOneIsStillWaiting() {
        List<ApprovalRequest> pending = requests(ApprovalStatus.PENDING, 3);
        MessageCard prompt = ApprovalCards.batch(pending, prompts(pending), null);
        List<ApprovalRequest> now = List.of(request(1, ApprovalStatus.EXECUTED), request(2, ApprovalStatus.DENIED),
                request(3, ApprovalStatus.PENDING));

        MessageCard settled = ApprovalCards.settledBatch(prompt, now, null);

        assertEquals(CardState.NEEDS_YOU, settled.state());
        assertEquals(CardState.DONE, settled.fields().get(0).mark().orElseThrow());
        assertEquals(CardState.DONE, settled.fields().get(1).mark().orElseThrow());
        assertEquals(CardState.NEEDS_YOU, settled.fields().get(2).mark().orElseThrow());
        assertTrue(settled.fields().get(0).value().value().contains("Approved and done."));
        assertTrue(settled.fields().get(1).value().value().contains("Denied, so nothing ran."));
        assertEquals(2, settled.actions().size());
    }

    @Test
    void whenNothingWaitsTheButtonsAndTheExpiryGoAndTheCardTakesTheWorstOutcome() {
        List<ApprovalRequest> pending = requests(ApprovalStatus.PENDING, 3);
        MessageCard prompt = ApprovalCards.batch(pending, prompts(pending), null);
        List<ApprovalRequest> done = List.of(request(1, ApprovalStatus.EXECUTED), request(2, ApprovalStatus.EXECUTED),
                request(3, ApprovalStatus.FAILED));

        MessageCard settled = ApprovalCards.settledBatch(prompt, done, null);

        assertEquals(CardState.FAILED, settled.state());
        assertTrue(settled.actions().isEmpty());
        assertFalse(settled.lines().stream().anyMatch(line -> line.value().startsWith("Expires")));
    }

    @Test
    void whileSomethingStillRunsTheCardIsWorking() {
        List<ApprovalRequest> pending = requests(ApprovalStatus.PENDING, 2);
        MessageCard prompt = ApprovalCards.batch(pending, prompts(pending), null);

        MessageCard settled = ApprovalCards.settledBatch(prompt,
                List.of(request(1, ApprovalStatus.EXECUTED), request(2, ApprovalStatus.EXECUTING)), null);

        assertEquals(CardState.WORKING, settled.state());
        assertTrue(settled.actions().isEmpty());
    }
}

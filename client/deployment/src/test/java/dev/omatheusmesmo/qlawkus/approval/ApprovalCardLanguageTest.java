package dev.omatheusmesmo.qlawkus.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.MessageCard;

/**
 * The words of an approval card follow the conversation's reply language, in Portuguese and English, and anything
 * else reads English. The commands and the button payloads never change with the language.
 */
class ApprovalCardLanguageTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private static ApprovalRequest request(ApprovalStatus status, Duration lifetime) {
        return new ApprovalRequest(ID, "sendEmail", "{}", "hash", "send mail", "telegram:42", "telegram", "42",
                status, NOW, NOW.plus(lifetime), null, null, null);
    }

    @Test
    void aPortuguesePromptSaysEverythingInPortugueseButKeepsTheCommandsAndPayloads() {
        MessageCard card = ApprovalCards.prompt(request(ApprovalStatus.PENDING, Duration.ofHours(24)),
                Optional.empty(), "", "pt");

        assertEquals("Aprovação necessária", card.title());
        assertEquals("Executar sendEmail", card.lines().get(0).value());
        assertEquals("Expira em 24 h", card.lines().get(1).value());
        assertEquals("Pedido " + ID, card.footer().orElseThrow());
        CardAction approve = card.actions().get(0);
        CardAction deny = card.actions().get(1);
        assertEquals("Aprovar", approve.label());
        assertEquals("Negar", deny.label());
        assertEquals("/approve " + ID, approve.command());
        assertEquals("/deny " + ID, deny.command());
        assertEquals(ApprovalCards.approvePayload(ID), approve.payload());
        assertEquals(ApprovalCards.denyPayload(ID), deny.payload());
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "en", "fr", "pt-BR", "" })
    void anyOtherLanguageReadsEnglishExceptPortugueseWithARegion(String language) {
        MessageCard card = ApprovalCards.prompt(request(ApprovalStatus.PENDING, Duration.ofHours(24)),
                Optional.empty(), "", language);

        boolean portuguese = "pt-BR".equals(language);
        assertEquals(portuguese ? "Aprovação necessária" : "Approval needed", card.title());
    }

    @Test
    void aToolsOwnTitleAndSummaryAreKeptWhileTheDefaultButtonsAreTranslated() {
        ApprovalEffect effect = ApprovalEffect.of("Approve sending an email?", "Send an email to ana@example.com");

        MessageCard card = ApprovalCards.prompt(request(ApprovalStatus.PENDING, Duration.ofHours(24)),
                Optional.of(effect), "", "pt");

        assertEquals("Approve sending an email?", card.title());
        assertEquals("Aprovar", card.actions().get(0).label());
    }

    @Test
    void aToolsOwnButtonLabelsAreNeverReplaced() {
        ApprovalEffect effect = new ApprovalEffect("Approve deleting?", "Delete it", "Delete", "Keep");

        MessageCard card = ApprovalCards.prompt(request(ApprovalStatus.PENDING, Duration.ofHours(24)),
                Optional.of(effect), "", "pt");

        assertEquals("Delete", card.actions().get(0).label());
        assertEquals("Keep", card.actions().get(1).label());
    }

    @Test
    void aDeniedPortuguesePromptSettlesInPortugueseWithoutButtons() {
        ApprovalRequest pending = request(ApprovalStatus.PENDING, Duration.ofHours(24));
        MessageCard prompt = ApprovalCards.prompt(pending, Optional.empty(), "", "pt");

        MessageCard settled = ApprovalCards.settled(prompt, request(ApprovalStatus.DENIED, Duration.ofHours(24)), "pt");

        assertEquals("Aprovação necessária", settled.title());
        assertEquals("Negado, então nada foi executado.", settled.lines().get(1).value());
        assertEquals(0, settled.actions().size());
        assertFalse(settled.lines().stream().anyMatch(line -> line.value().startsWith("Expira")));
    }

    @ParameterizedTest
    @ValueSource(strings = { "PENDING", "APPROVED", "EXECUTING", "EXECUTED", "DENIED", "FAILED", "EXPIRED",
            "NEEDS_REVIEW", "CLOSED" })
    void everyOutcomeHasAPortugueseSentenceThatDiffersFromTheEnglishOne(String status) {
        ApprovalRequest settledRequest = request(ApprovalStatus.valueOf(status), Duration.ofHours(24));
        MessageCard prompt = ApprovalCards.prompt(request(ApprovalStatus.PENDING, Duration.ofHours(24)),
                Optional.empty(), "", "pt");
        MessageCard english = ApprovalCards.prompt(request(ApprovalStatus.PENDING, Duration.ofHours(24)),
                Optional.empty(), "", "en");

        String pt = ApprovalCards.settled(prompt, settledRequest, "pt").lines().get(1).value();
        String en = ApprovalCards.settled(english, settledRequest, "en").lines().get(1).value();

        assertFalse(pt.isBlank());
        assertFalse(pt.equals(en), pt);
    }

    @Test
    void relativeExpiryReadsInBothLanguages() {
        assertEquals("less than a minute", ApprovalCards.relative(Duration.ofSeconds(20), "en"));
        assertEquals("menos de um minuto", ApprovalCards.relative(Duration.ofSeconds(20), "pt"));
        assertEquals("90 min", ApprovalCards.relative(Duration.ofMinutes(90), "pt"));
        assertEquals("24 h", ApprovalCards.relative(Duration.ofHours(24), "pt"));
        assertEquals("3 days", ApprovalCards.relative(Duration.ofDays(3), "en"));
        assertEquals("3 dias", ApprovalCards.relative(Duration.ofDays(3), "pt"));
    }
}

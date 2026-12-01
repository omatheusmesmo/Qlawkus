package dev.omatheusmesmo.qlawkus.messaging.slack;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.brand.BrandTokens;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SlackCardBlocksTest {

    private static final BrandTokens BRAND = new BrandTokens("Qlawkus", "#F5821F", "#43A35F", "#C0392B",
            Optional.empty(), "Your own agent, on your own machine.");
    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void anApprovalCardIsOneAttachmentWithItsColourHeaderFieldsAndCommandLineAndNoButtons() throws Exception {
        JsonNode expected = JSON.readTree("""
                [{"color":"#C0392B","blocks":[
                  {"type":"header","text":{"type":"plain_text","text":"%s Approval needed"}},
                  {"type":"section","text":{"type":"mrkdwn","text":"Qlawkus wants to run a shell command."}},
                  {"type":"section","fields":[{"type":"mrkdwn","text":"*Tool*\\nsendEmail"},{"type":"mrkdwn","text":"*Expires*\\n10:01"}]},
                  {"type":"section","text":{"type":"mrkdwn","text":"Reply /approve %s or /deny %s."}}
                ]}]
                """.formatted(BrandMarks.NEEDS_YOU, ID, ID));
        MessageCard card = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, "Approval needed")
                .line(new UntrustedText("Qlawkus wants to run a shell command."))
                .field("Tool", new OwnedText("sendEmail"))
                .field("Expires", new OwnedText("10:01"))
                .action(new CardAction("Approve", ApprovalCards.approvePayload(ID), "/approve " + ID, CardTone.POSITIVE))
                .action(new CardAction("Deny", ApprovalCards.denyPayload(ID), "/deny " + ID, CardTone.NEGATIVE))
                .build();

        assertEquals(expected, JSON.valueToTree(SlackCardBlocks.attachments(card, BRAND)));
    }

    @Test
    void theColourBarTakesTheStateColourFromTheBrandTokens() {
        assertEquals("#F5821F", colourOf(CardState.WORKING));
        assertEquals("#F5821F", colourOf(CardState.WAITING));
        assertEquals("#43A35F", colourOf(CardState.DONE));
        assertEquals("#C0392B", colourOf(CardState.NEEDS_YOU));
        assertEquals("#C0392B", colourOf(CardState.FAILED));
    }

    @Test
    void untrustedTextIsEscapedSoItCannotMentionLinkOrFormat() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.WORKING, "Working")
                .line(new UntrustedText("<!channel> A & B *bold*"))
                .build();

        JsonNode line = JSON.valueToTree(SlackCardBlocks.attachments(card, BRAND)).get(0).get("blocks").get(1);

        assertEquals("&lt;!channel&gt; A &amp; B *​bold*​", line.get("text").get("text").asText());
    }

    @Test
    void theTitleIsPlainTextSoNothingInItIsFormatted() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.DONE, "Crew *done*").build();

        JsonNode header = JSON.valueToTree(SlackCardBlocks.attachments(card, BRAND)).get(0).get("blocks").get(0);

        assertEquals("plain_text", header.get("text").get("type").asText());
        assertEquals(BrandMarks.DONE + " Crew *done*", header.get("text").get("text").asText());
    }

    @Test
    void theFallbackTextIsTheTextCardRenderedForSlack() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.DONE, "Crew finished")
                .line(new OwnedText("Three tasks & one *star*"))
                .build();

        assertEquals(BrandMarks.DONE + " *Crew finished*\nThree tasks &amp; one *​star*​",
                SlackCardBlocks.fallbackText(card));
    }

    private static String colourOf(CardState state) {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, state, "Title").build();
        return SlackCardBlocks.attachments(card, BRAND).getFirst().color();
    }
}

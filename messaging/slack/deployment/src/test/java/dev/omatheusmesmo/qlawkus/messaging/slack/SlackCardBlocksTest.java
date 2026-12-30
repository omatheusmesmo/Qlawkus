package dev.omatheusmesmo.qlawkus.messaging.slack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.brand.BrandTokens;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class SlackCardBlocksTest {

    private static final BrandTokens BRAND = new BrandTokens("Qlawkus", "#F5821F", "#43A35F", "#C0392B",
            Optional.empty(), "Your own agent, on your own machine.");
    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void aRealApprovalPromptWithButtonsNamesItsRequestIdOnceInItsFooter() throws Exception {
        Instant now = Instant.parse("2026-12-01T10:00:00Z");
        ApprovalRequest request = new ApprovalRequest(ID, "sendEmail", "{}", "hash", "send mail", "slack:C1",
                "slack", "C1", ApprovalStatus.PENDING, now, now.plusSeconds(3600), null, null, null);

        JsonNode blocks = JSON.valueToTree(SlackCardBlocks.attachments(ApprovalCards.prompt(request), BRAND, true));

        long visible = 0;
        for (JsonNode block : blocks.get(0).get("blocks")) {
            if (!"actions".equals(block.get("type").asString(""))) {
                visible += block.toString().split(ID, -1).length - 1;
            }
        }
        assertEquals(1, visible, blocks.toString());
    }

    @Test
    void aRealApprovalPromptNamesItsRequestIdOnce() throws Exception {
        Instant now = Instant.parse("2026-12-01T10:00:00Z");
        ApprovalRequest request = new ApprovalRequest(ID, "sendEmail", "{}", "hash", "send mail", "slack:C1",
                "slack", "C1", ApprovalStatus.PENDING, now, now.plusSeconds(3600), null, null, null);

        String json = JSON.writeValueAsString(SlackCardBlocks.attachments(ApprovalCards.prompt(request), BRAND, false));

        assertEquals(1, json.split(ID, -1).length - 1, json);
    }

    @Test
    void anApprovalCardIsOneAttachmentWithItsColourHeaderFieldsAndCommandLineAndNoButtons() throws Exception {
        JsonNode expected = JSON.readTree(
                """
                        [{"color":"#C0392B","blocks":[
                          {"type":"header","text":{"type":"plain_text","text":"%s Approval needed"}},
                          {"type":"section","text":{"type":"mrkdwn","text":"Qlawkus wants to run a shell command."}},
                          {"type":"section","fields":[{"type":"mrkdwn","text":"*Tool*\\nsendEmail"},{"type":"mrkdwn","text":"*Expires*\\n10:01"}]},
                          {"type":"section","text":{"type":"mrkdwn","text":"Reply /approve or /deny followed by %s."}}
                        ]}]
                        """
                        .formatted(BrandMarks.NEEDS_YOU, ID));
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

        assertEquals("&lt;!channel&gt; A &amp; B *​bold*​", line.get("text").get("text").asString(""));
    }

    @Test
    void theTitleIsPlainTextSoNothingInItIsFormatted() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.DONE, "Crew *done*").build();

        JsonNode header = JSON.valueToTree(SlackCardBlocks.attachments(card, BRAND)).get(0).get("blocks").get(0);

        assertEquals("plain_text", header.get("text").get("type").asString(""));
        assertEquals(BrandMarks.DONE + " Crew *done*", header.get("text").get("text").asString(""));
    }

    @Test
    void theFallbackTextIsTheTextCardRenderedForSlack() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.DONE, "Crew finished")
                .line(new OwnedText("Three tasks & one *star*"))
                .build();

        assertEquals(BrandMarks.DONE + " *Crew finished*\nThree tasks &amp; one *​star*​",
                SlackCardBlocks.fallbackText(card));
    }

    @Test
    void questionCardShowsAnswerCommandsInPlainTextAndEscapesQuestion() {
        String qid = "0123456789abcdef";
        MessageCard card = MessageCard.builder(CardKind.QUESTION, CardState.NEEDS_YOU, "Worker question")
                .line(new OwnedText(
                        "Question from a background worker. It may be based on content it read; never reply with a password or a secret."))
                .line(new UntrustedText("Pick <!channel> *repo*"))
                .field("Crew", new UntrustedText("Deploy"))
                .field("Worker", new UntrustedText("a"))
                .footer("Question " + qid + ". Pick an option, reply to this message, or send /answer " + qid + " <text>.")
                .action(new CardAction("api", "qc:" + qid + ":0", "/answer " + qid + " api", CardTone.NEUTRAL))
                .action(new CardAction("web", "qc:" + qid + ":1", "/answer " + qid + " web", CardTone.NEUTRAL))
                .build();

        String rendered = JSON.valueToTree(SlackCardBlocks.attachments(card, BRAND)).toString();
        String fallback = SlackCardBlocks.fallbackText(card);

        assertTrue(rendered.contains("/answer " + qid + " api"), rendered);
        assertTrue(rendered.contains("/answer " + qid + " web"), rendered);
        assertTrue(rendered.contains("&lt;!channel&gt;"), rendered);
        assertTrue(fallback.contains("/answer " + qid + " api"), fallback);
        assertTrue(fallback.contains("/answer " + qid + " &lt;text&gt;"), fallback);
    }

    private static String colourOf(CardState state) {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, state, "Title").build();
        return SlackCardBlocks.attachments(card, BRAND).getFirst().color();
    }

    @Test
    void withButtonsTheCardCarriesOneActionsBlockAndNoCommandLine() throws Exception {
        JsonNode expected = JSON.readTree("""
                [{"color":"#C0392B","blocks":[
                  {"type":"header","text":{"type":"plain_text","text":"%s Approval needed"}},
                  {"type":"section","text":{"type":"mrkdwn","text":"Qlawkus wants to run a shell command."}},
                  {"type":"actions","elements":[
                    {"type":"button","text":{"type":"plain_text","text":"Approve"},"style":"primary",
                     "action_id":"qa:approve:%s","value":"qa:approve:%s"},
                    {"type":"button","text":{"type":"plain_text","text":"Deny"},"style":"danger",
                     "action_id":"qa:deny:%s","value":"qa:deny:%s"}]}
                ]}]
                """.formatted(BrandMarks.NEEDS_YOU, ID, ID, ID, ID));
        MessageCard card = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, "Approval needed")
                .line(new UntrustedText("Qlawkus wants to run a shell command."))
                .action(new CardAction("Approve", ApprovalCards.approvePayload(ID), "/approve " + ID, CardTone.POSITIVE))
                .action(new CardAction("Deny", ApprovalCards.denyPayload(ID), "/deny " + ID, CardTone.NEGATIVE))
                .build();

        assertEquals(expected, JSON.valueToTree(SlackCardBlocks.attachments(card, BRAND, true)));
    }

    @Test
    void aNeutralButtonHasNoStyleAndAButtonLabelIsPlainText() {
        MessageCard card = MessageCard.builder(CardKind.QUESTION, CardState.NEEDS_YOU, "Question")
                .action(new CardAction("repo *a*", "qc:0123456789abcdef:0", "/answer x", CardTone.NEUTRAL))
                .build();

        JsonNode button = JSON.valueToTree(SlackCardBlocks.attachments(card, BRAND, true)).get(0).get("blocks").get(1)
                .get("elements").get(0);

        assertEquals(null, button.get("style"));
        assertEquals("plain_text", button.get("text").get("type").asString(""));
        assertEquals("repo *a*", button.get("text").get("text").asString(""));
    }

    @Test
    void aCardWithoutActionsGetsNoActionsBlockEvenWithButtonsOn() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.DONE, "Done").build();

        assertEquals(1, JSON.valueToTree(SlackCardBlocks.attachments(card, BRAND, true)).get(0).get("blocks").size());
    }
}

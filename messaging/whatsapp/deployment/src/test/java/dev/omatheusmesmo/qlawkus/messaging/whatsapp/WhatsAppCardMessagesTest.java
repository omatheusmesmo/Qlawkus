package dev.omatheusmesmo.qlawkus.messaging.whatsapp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;

class WhatsAppCardMessagesTest {

    private static final String ID = "0123456789abcdef0123456789abcdef";

    @Test
    void threeOptionsAreReplyButtonsWhoseIdsAreTheButtonPayloads() {
        WhatsAppApiClient.Interactive interactive = WhatsAppCardMessages.interactive(
                card(approve(), deny(), action("Later", "qa:later:" + ID, CardTone.NEUTRAL)))
                .orElseThrow();

        assertEquals("button", interactive.type());
        List<WhatsAppApiClient.Interactive.Button> buttons = interactive.action().buttons();
        assertEquals(3, buttons.size());
        assertEquals("reply", buttons.get(0).type());
        assertEquals(ApprovalCards.approvePayload(ID), buttons.get(0).reply().id());
        assertEquals("Approve", buttons.get(0).reply().title());
        assertEquals(ApprovalCards.denyPayload(ID), buttons.get(1).reply().id());
        assertEquals("Deny", buttons.get(1).reply().title());
    }

    @Test
    void fourOptionsAreAListWithOneRowPerOption() {
        WhatsAppApiClient.Interactive interactive = WhatsAppCardMessages.interactive(
                card(approve(), deny(), action("Later", "qa:later:" + ID, CardTone.NEUTRAL),
                        action("Never", "qa:never:" + ID, CardTone.NEUTRAL)))
                .orElseThrow();

        assertEquals("list", interactive.type());
        assertNull(interactive.action().buttons());
        List<WhatsAppApiClient.Interactive.Row> rows = interactive.action().sections().getFirst().rows();
        assertEquals(List.of(ApprovalCards.approvePayload(ID), ApprovalCards.denyPayload(ID), "qa:later:" + ID,
                "qa:never:" + ID), rows.stream().map(WhatsAppApiClient.Interactive.Row::id).toList());
        assertEquals("Never", rows.get(3).title());
    }

    @Test
    void aCardWithoutOptionsHasNoInteractiveMessage() {
        assertTrue(WhatsAppCardMessages.interactive(card()).isEmpty());
    }

    @Test
    void theBodyIsTheMarkAndBoldTitleThenTheLinesAndFieldsWithoutTheCommandLine() {
        MessageCard card = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, "Approval needed")
                .line(new UntrustedText("Qlawkus wants to run a shell command."))
                .field("Tool", new OwnedText("sendEmail"))
                .action(approve())
                .action(deny())
                .build();

        assertEquals(BrandMarks.NEEDS_YOU + " *Approval needed*\nQlawkus wants to run a shell command.\nTool: sendEmail",
                WhatsAppCardMessages.interactive(card).orElseThrow().body().text());
    }

    @Test
    void untrustedBodyTextCannotFormatTheMessage() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.WORKING, "Working")
                .line(new UntrustedText("*loud* and _soft_"))
                .action(approve())
                .build();

        String body = WhatsAppCardMessages.interactive(card).orElseThrow().body().text();

        assertTrue(body.endsWith("*​loud*​ and _​soft_​"), body);
    }

    @Test
    void theHeadlineIsOnlyTheMarkAndTheBoldTitle() {
        MessageCard card = MessageCard.builder(CardKind.CREW, CardState.DONE, "Crew finished")
                .line(new OwnedText("Three tasks done."))
                .footer("Took 4 minutes")
                .build();

        assertEquals(BrandMarks.DONE + " *Crew finished*", WhatsAppCardMessages.headline(card));
    }

    private static MessageCard card(CardAction... actions) {
        MessageCard.Builder builder = MessageCard.builder(CardKind.APPROVAL, CardState.NEEDS_YOU, "Approval needed");
        for (CardAction action : actions) {
            builder.action(action);
        }
        return builder.build();
    }

    private static CardAction approve() {
        return new CardAction("Approve", ApprovalCards.approvePayload(ID), "/approve " + ID, CardTone.POSITIVE);
    }

    private static CardAction deny() {
        return new CardAction("Deny", ApprovalCards.denyPayload(ID), "/deny " + ID, CardTone.NEGATIVE);
    }

    private static CardAction action(String label, String payload, CardTone tone) {
        return new CardAction(label, payload, "/" + label.toLowerCase(), tone);
    }
}

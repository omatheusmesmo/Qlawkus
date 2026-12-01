package dev.omatheusmesmo.qlawkus.messaging.discord;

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
import discord4j.discordjson.json.AllowedMentionsData;
import discord4j.discordjson.json.ComponentData;
import discord4j.discordjson.json.EmbedData;
import discord4j.discordjson.json.MessageCreateRequest;
import discord4j.discordjson.json.MessageEditRequest;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiscordCardMessagesTest {

    private static final BrandTokens BRAND = new BrandTokens("Qlawkus", "#F5821F", "#43A35F", "#C0392B",
            Optional.empty(), "Your own agent, on your own machine.");
    private static final String NONCE = "nonce-1";
    private static final UnaryOperator<String> PLAIN = UnaryOperator.identity();
    private static final String REQUEST_ID = "0123456789abcdef0123456789abcdef";
    private static final int ACCENT = 0xF5821F;
    private static final int POSITIVE = 0x43A35F;
    private static final int ATTENTION = 0xC0392B;
    private static final int COMPONENTS_V2 = 1 << 15;
    private static final int ACTION_ROW = 1;
    private static final int BUTTON = 2;
    private static final int CONTAINER = 17;
    private static final int TEXT_DISPLAY = 10;
    private static final int SEPARATOR = 14;
    private static final int SUCCESS = 3;
    private static final int DANGER = 4;

    @Test
    void accentFollowsTheStateAndTheBrandTokens() {
        assertEquals(ACCENT, DiscordCardMessages.accent(CardState.WORKING, BRAND));
        assertEquals(ACCENT, DiscordCardMessages.accent(CardState.WAITING, BRAND));
        assertEquals(POSITIVE, DiscordCardMessages.accent(CardState.DONE, BRAND));
        assertEquals(ATTENTION, DiscordCardMessages.accent(CardState.NEEDS_YOU, BRAND));
        assertEquals(ATTENTION, DiscordCardMessages.accent(CardState.FAILED, BRAND));
    }

    @Test
    void aCardIsAContainerWithItsAccentTextSeparatorAndApprovalButtonsAndNoContent() {
        MessageCreateRequest request = DiscordCardMessages.componentsRequest(approval(CardState.NEEDS_YOU), BRAND, PLAIN, NONCE);

        assertEquals(COMPONENTS_V2, request.flags().get());
        assertTrue(request.content().isAbsent());
        assertTrue(request.embeds().isAbsent());
        ComponentData container = request.components().get().getFirst();
        assertEquals(CONTAINER, container.type());
        assertEquals(ATTENTION, container.accentColor().get().orElseThrow());
        List<ComponentData> parts = container.components().get();
        assertEquals(TEXT_DISPLAY, parts.get(0).type());
        assertEquals(SEPARATOR, parts.get(1).type());
        assertEquals(ACTION_ROW, parts.get(2).type());
        List<ComponentData> buttons = parts.get(2).components().get();
        assertEquals(ApprovalCards.approvePayload(REQUEST_ID), buttons.get(0).customId().get());
        assertEquals(ApprovalCards.denyPayload(REQUEST_ID), buttons.get(1).customId().get());
        assertEquals(BUTTON, buttons.get(0).type());
        assertEquals(SUCCESS, buttons.get(0).style().get());
        assertEquals(DANGER, buttons.get(1).style().get());
    }

    @Test
    void aCardWithoutActionsHasNoButtonRow() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.DONE, "Crew finished")
                .line(new OwnedText("Three tasks done."))
                .build();

        List<ComponentData> parts = DiscordCardMessages.componentsRequest(card, BRAND, PLAIN, NONCE)
                .components().get().getFirst().components().get();

        assertEquals(List.of(TEXT_DISPLAY), parts.stream().map(ComponentData::type).toList());
    }

    @Test
    void theTitleCarriesTheStatusMarkAndModelTextCannotFormatOrLink() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.WORKING, "Working")
                .line(new UntrustedText("@everyone **pwn** [go](https://evil.example)"))
                .build();

        String text = textOf(DiscordCardMessages.componentsRequest(card, BRAND, PLAIN, NONCE));

        assertTrue(text.startsWith(BrandMarks.WORKING + " **Working**"), text);
        assertTrue(text.contains("\\*\\*pwn\\*\\*"), text);
        assertTrue(text.contains("\\[go\\]\\(https://evil.example\\)"), text);
    }

    @Test
    void theEmbedFallbackCarriesTheSameStateAccentAndTextWithoutComponentsV2() {
        MessageCard card = approval(CardState.DONE);

        MessageCreateRequest request = DiscordCardMessages.embedRequest(card, BRAND, PLAIN, NONCE);

        EmbedData embed = request.embeds().get().getFirst();
        assertEquals(POSITIVE, embed.color().get());
        assertEquals(textOf(DiscordCardMessages.componentsRequest(card, BRAND, PLAIN, NONCE)), embed.description().get());
        assertTrue(request.flags().isAbsent());
        assertEquals(ACTION_ROW, request.components().get().getFirst().type());
    }

    @Test
    void theEditReplacesTheCardOnTheSameMessageWithTheNewState() {
        MessageEditRequest edit = DiscordCardMessages.componentsEdit(approval(CardState.DONE), BRAND, PLAIN);

        assertTrue(edit.content().isAbsent());
        assertEquals(POSITIVE, edit.components().get().orElseThrow().getFirst().accentColor().get().orElseThrow());
    }

    @Test
    void theEmbedEditReplacesTheFallbackCardWithTheNewState() {
        MessageEditRequest edit = DiscordCardMessages.embedEdit(approval(CardState.FAILED), BRAND, PLAIN);

        assertEquals(ATTENTION, edit.embeds().get().orElseThrow().getFirst().color().get());
    }

    @Test
    void everySystemMessageSuppressesEveryMention() {
        MessageCard card = approval(CardState.NEEDS_YOU);

        assertNoMentions(DiscordCardMessages.componentsRequest(card, BRAND, PLAIN, NONCE).allowedMentions().get());
        assertNoMentions(DiscordCardMessages.embedRequest(card, BRAND, PLAIN, NONCE).allowedMentions().get());
        assertNoMentions(DiscordCardMessages.textRequest("hello", NONCE).allowedMentions().get());
        assertNoMentions(DiscordCardMessages.componentsEdit(card, BRAND, PLAIN).allowedMentions().get().orElseThrow());
        assertNoMentions(DiscordCardMessages.embedEdit(card, BRAND, PLAIN).allowedMentions().get().orElseThrow());
    }

    @Test
    void theApplicationEmojiReplacesTheMarkInEveryFormOfTheCard() {
        UnaryOperator<String> uploaded = text -> text.replace(BrandMarks.NEEDS_YOU, "<:qlawkus_needs_you:102>");
        MessageCard card = approval(CardState.NEEDS_YOU);

        String text = textOf(DiscordCardMessages.componentsRequest(card, BRAND, uploaded, NONCE));

        assertTrue(text.startsWith("<:qlawkus_needs_you:102> **Approval needed**"), text);
        assertEquals(text, DiscordCardMessages.embedRequest(card, BRAND, uploaded, NONCE).embeds().get().getFirst()
                .description().get());
        assertTrue(DiscordCardMessages.componentsEdit(card, BRAND, uploaded).components().get().orElseThrow()
                .getFirst().components().get().getFirst().content().get().startsWith("<:qlawkus_needs_you:102>"));
    }

    private static void assertNoMentions(AllowedMentionsData mentions) {
        assertTrue(mentions.parse().get().isEmpty());
        assertFalse(mentions.roles().isPresent());
        assertFalse(mentions.users().isPresent());
    }

    private static String textOf(MessageCreateRequest request) {
        return request.components().get().getFirst().components().get().getFirst().content().get();
    }

    private static MessageCard approval(CardState state) {
        return MessageCard.builder(CardKind.APPROVAL, state, "Approval needed")
                .line(new OwnedText("Qlawkus wants to run a shell command."))
                .action(new CardAction("Approve", ApprovalCards.approvePayload(REQUEST_ID), "/approve " + REQUEST_ID,
                        CardTone.POSITIVE))
                .action(new CardAction("Deny", ApprovalCards.denyPayload(REQUEST_ID), "/deny " + REQUEST_ID,
                        CardTone.NEGATIVE))
                .build();
    }
}

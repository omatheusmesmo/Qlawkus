package dev.omatheusmesmo.qlawkus.messaging.discord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

import org.junit.jupiter.api.Test;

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
        MessageCreateRequest request = DiscordCardMessages.componentsRequest(approval(CardState.NEEDS_YOU), BRAND, PLAIN,
                NONCE);

        assertEquals(COMPONENTS_V2, request.flags().get());
        assertTrue(request.content().isAbsent());
        assertTrue(request.embeds().isAbsent());
        ComponentData container = request.components().get().getFirst();
        assertEquals(CONTAINER, container.type());
        assertEquals(ATTENTION, container.accentColor().get().orElseThrow());
        List<ComponentData> parts = container.components().get();
        long textBlocks = parts.stream().filter(part -> part.type() == TEXT_DISPLAY).count();
        assertTrue(textBlocks >= 2);
        assertTrue(parts.stream().anyMatch(part -> part.type() == SEPARATOR));
        ComponentData buttonRow = parts.stream().filter(part -> part.type() == ACTION_ROW).findFirst().orElseThrow();
        assertEquals(ACTION_ROW, parts.get(parts.size() - 1).type());
        List<ComponentData> buttons = buttonRow.components().get();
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

        assertEquals(2, parts.stream().filter(part -> part.type() == TEXT_DISPLAY).count());
    }

    @Test
    void matrixActionsAreSplitIntoDiscordRowsOfAtMostFiveButtons() {
        MessageCard.Builder card = MessageCard.builder(CardKind.NOTICE, CardState.NEEDS_YOU, "Permissions");
        for (int index = 0; index < 9; index++) {
            card.action(new CardAction("Cell " + index, "qp:" + index, "/permissions", CardTone.NEUTRAL));
        }

        List<ComponentData> rows = DiscordCardMessages.componentsRequest(card.build(), BRAND, PLAIN, NONCE)
                .components().get().getFirst().components().get().stream()
                .filter(part -> part.type() == ACTION_ROW).toList();

        assertEquals(2, rows.size());
        assertEquals(List.of(5, 4), rows.stream().map(row -> row.components().get().size()).toList());
    }

    @Test
    void theTitleCarriesTheStatusMarkAndModelTextCannotFormatOrLink() {
        MessageCard card = MessageCard.builder(CardKind.NOTICE, CardState.WORKING, "Working")
                .line(new UntrustedText("@everyone **pwn** [go](https://evil.example)"))
                .build();

        List<String> blocks = textBlocksOf(DiscordCardMessages.componentsRequest(card, BRAND, PLAIN, NONCE));

        assertTrue(blocks.getFirst().startsWith(BrandMarks.WORKING + " **Working**"), blocks.getFirst());
        String body = blocks.get(1);
        assertTrue(body.contains("\\*\\*pwn\\*\\*"), body);
        assertTrue(body.contains("\\[go\\]\\(https://evil.example\\)"), body);
    }

    @Test
    void aCardIsAHeaderWithItsProgressOneBodyAndASmallFooter() {
        MessageCard card = MessageCard.builder(CardKind.CREW, CardState.WORKING, "Crew running")
                .line(new UntrustedText("release check"))
                .field(CardState.DONE, "Worker 1", new UntrustedText("changelog (DONE)"))
                .field(CardState.WORKING, "Worker 2", new UntrustedText("build (RUNNING)"))
                .progress(1, 2)
                .footer("Crew 7f3a")
                .build();

        List<ComponentData> parts = DiscordCardMessages.componentsRequest(card, BRAND, PLAIN, NONCE)
                .components().get().getFirst().components().get();

        assertEquals(List.of(TEXT_DISPLAY, SEPARATOR, TEXT_DISPLAY, TEXT_DISPLAY),
                parts.stream().map(ComponentData::type).toList());
        String header = parts.get(0).content().get();
        assertTrue(header.startsWith(BrandMarks.WORKING + " **Crew running**\n"), header);
        assertTrue(header.contains(BrandMarks.progress(1, 2)), header);
        String body = parts.get(2).content().get();
        assertEquals("release check\n" + BrandMarks.DONE + " **Worker 1** changelog \\(DONE\\)\n"
                + BrandMarks.WORKING + " **Worker 2** build \\(RUNNING\\)", body);
        assertEquals("-# Crew 7f3a", parts.get(3).content().get());
    }

    @Test
    void theEmbedFallbackCarriesTheSameStateAccentAndTextWithoutComponentsV2() {
        MessageCard card = approval(CardState.DONE);

        MessageCreateRequest request = DiscordCardMessages.embedRequest(card, BRAND, PLAIN, NONCE);

        EmbedData embed = request.embeds().get().getFirst();
        assertEquals(POSITIVE, embed.color().get());
        assertEquals(DiscordCardMessages.text(card, PLAIN), embed.description().get());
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

        String title = titleOf(DiscordCardMessages.componentsRequest(card, BRAND, uploaded, NONCE));

        assertTrue(title.startsWith("<:qlawkus_needs_you:102> **Approval needed**"), title);
        assertEquals(DiscordCardMessages.text(card, uploaded),
                DiscordCardMessages.embedRequest(card, BRAND, uploaded, NONCE).embeds().get().getFirst()
                        .description().get());
        assertTrue(DiscordCardMessages.componentsEdit(card, BRAND, uploaded).components().get().orElseThrow()
                .getFirst().components().get().getFirst().content().get().startsWith("<:qlawkus_needs_you:102>"));
    }

    private static void assertNoMentions(AllowedMentionsData mentions) {
        assertTrue(mentions.parse().get().isEmpty());
        assertFalse(mentions.roles().isPresent());
        assertFalse(mentions.users().isPresent());
    }

    private static String titleOf(MessageCreateRequest request) {
        return textBlocksOf(request).getFirst();
    }

    private static List<String> textBlocksOf(MessageCreateRequest request) {
        return request.components().get().getFirst().components().get().stream()
                .filter(part -> part.type() == TEXT_DISPLAY)
                .map(part -> part.content().get())
                .toList();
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

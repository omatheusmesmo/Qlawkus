package dev.omatheusmesmo.qlawkus.messaging.discord;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

import dev.omatheusmesmo.qlawkus.brand.BrandTokens;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;
import dev.omatheusmesmo.qlawkus.messaging.card.CardTextRenderer;
import discord4j.discordjson.json.AllowedMentionsData;
import discord4j.discordjson.json.ComponentData;
import discord4j.discordjson.json.EmbedData;
import discord4j.discordjson.json.MessageCreateRequest;
import discord4j.discordjson.json.MessageEditRequest;

/**
 * The Discord payloads of a system message. A card is a Components V2 container with the state's accent: a
 * header, a divider, one body, a subtext footer and the buttons after another divider. The embed and
 * plain-text forms carry the same text and colour for the platforms that refuse V2. Every system message
 * suppresses every mention, so nothing in a card, however it was worded, can ping anyone.
 */
final class DiscordCardMessages {

    static final int COMPONENTS_V2_FLAG = 1 << 15;
    static final int SUPPRESS_EMBEDS_FLAG = 1 << 2;

    private static final int CONTAINER = 17;
    private static final int TEXT_DISPLAY = 10;
    private static final int SEPARATOR = 14;
    private static final int SEPARATOR_SPACING = 1;
    private static final int BUTTONS_PER_ROW = 5;
    private static final AllowedMentionsData NO_MENTIONS = AllowedMentionsData.builder().parse(List.of()).build();

    private DiscordCardMessages() {
    }

    static MessageCreateRequest componentsRequest(MessageCard card, BrandTokens brand, UnaryOperator<String> marks,
            String nonce) {
        return MessageCreateRequest.builder()
                .flags(COMPONENTS_V2_FLAG)
                .components(List.of(container(card, brand, marks)))
                .allowedMentions(NO_MENTIONS)
                .nonce(nonce)
                .enforceNonce(true)
                .build();
    }

    static MessageCreateRequest embedRequest(MessageCard card, BrandTokens brand, UnaryOperator<String> marks,
            String nonce) {
        return MessageCreateRequest.builder()
                .embeds(List.of(embed(card, brand, marks)))
                .components(buttonRows(card))
                .allowedMentions(NO_MENTIONS)
                .nonce(nonce)
                .enforceNonce(true)
                .build();
    }

    static MessageCreateRequest textRequest(String text, String nonce) {
        return MessageCreateRequest.builder()
                .content(text)
                .flags(SUPPRESS_EMBEDS_FLAG)
                .allowedMentions(NO_MENTIONS)
                .nonce(nonce)
                .enforceNonce(true)
                .build();
    }

    static MessageCreateRequest proseRequest(String text, String nonce) {
        return MessageCreateRequest.builder()
                .content(text)
                .flags(SUPPRESS_EMBEDS_FLAG)
                .allowedMentions(NO_MENTIONS)
                .nonce(nonce)
                .enforceNonce(true)
                .build();
    }

    static MessageEditRequest componentsEdit(MessageCard card, BrandTokens brand, UnaryOperator<String> marks) {
        return MessageEditRequest.builder()
                .components(List.of(container(card, brand, marks)))
                .allowedMentions(NO_MENTIONS)
                .build();
    }

    static MessageEditRequest embedEdit(MessageCard card, BrandTokens brand, UnaryOperator<String> marks) {
        return MessageEditRequest.builder()
                .embeds(List.of(embed(card, brand, marks)))
                .components(buttonRows(card))
                .allowedMentions(NO_MENTIONS)
                .build();
    }

    static int accent(CardState state, BrandTokens brand) {
        String hex = switch (state) {
            case WORKING, WAITING -> brand.accent();
            case DONE -> brand.positive();
            case NEEDS_YOU, FAILED -> brand.attention();
        };
        return Integer.parseInt(hex.substring(1), 16);
    }

    static String text(MessageCard card, UnaryOperator<String> marks) {
        return marks.apply(CardTextRenderer.render(card, MessagingFormat.DISCORD_MARKDOWN));
    }

    private static ComponentData container(MessageCard card, BrandTokens brand, UnaryOperator<String> marks) {
        DiscordCardLayout.Blocks blocks = DiscordCardLayout.blocks(card, marks);
        List<ComponentData> parts = new ArrayList<>();
        parts.add(textDisplay(blocks.header()));
        blocks.body().ifPresent(body -> {
            parts.add(divider());
            parts.add(textDisplay(body));
        });
        blocks.footer().ifPresent(footer -> parts.add(textDisplay(footer)));
        if (!card.actions().isEmpty()) {
            parts.add(divider());
            parts.addAll(buttonRows(card));
        }
        return ComponentData.builder()
                .type(CONTAINER)
                .accentColor(accent(card.state(), brand))
                .components(parts)
                .build();
    }

    private static ComponentData textDisplay(String content) {
        return ComponentData.builder().type(TEXT_DISPLAY).content(content).build();
    }

    private static ComponentData divider() {
        return ComponentData.builder().type(SEPARATOR).divider(true).spacing(SEPARATOR_SPACING).build();
    }

    private static EmbedData embed(MessageCard card, BrandTokens brand, UnaryOperator<String> marks) {
        return EmbedData.builder()
                .color(accent(card.state(), brand))
                .description(text(card, marks))
                .build();
    }

    private static List<ComponentData> buttonRows(MessageCard card) {
        List<ComponentData> rows = new ArrayList<>();
        for (int start = 0; start < card.actions().size(); start += BUTTONS_PER_ROW) {
            rows.add(DiscordApprovalButtons.componentRow(card.actions().subList(start,
                    Math.min(start + BUTTONS_PER_ROW, card.actions().size()))));
        }
        return List.copyOf(rows);
    }
}

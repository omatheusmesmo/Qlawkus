package dev.omatheusmesmo.qlawkus.messaging.whatsapp;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.MessagingFormat;
import dev.omatheusmesmo.qlawkus.messaging.card.CardTextRenderer;

import java.util.List;
import java.util.Optional;

/**
 * Builds the payloads for a card WhatsApp draws natively: up to three options as reply buttons, four as a
 * list. The body is the card's text without its command line, since the options are the buttons. Button ids
 * are the action payloads, so a press arrives as the same payload a Telegram or Discord press carries.
 */
final class WhatsAppCardMessages {

    static final int MAX_REPLY_BUTTONS = 3;
    private static final String LIST_BUTTON = "Options";
    private static final String LIST_SECTION = "Choose";

    private WhatsAppCardMessages() {
    }

    static Optional<WhatsAppApiClient.Interactive> interactive(MessageCard card) {
        List<CardAction> options = card.actions();
        if (options.isEmpty()) {
            return Optional.empty();
        }
        WhatsAppApiClient.Interactive.Body body = new WhatsAppApiClient.Interactive.Body(body(card));
        if (options.size() <= MAX_REPLY_BUTTONS) {
            List<WhatsAppApiClient.Interactive.Button> buttons = options.stream()
                    .map(option -> new WhatsAppApiClient.Interactive.Button("reply",
                            new WhatsAppApiClient.Interactive.Reply(option.payload(), option.label())))
                    .toList();
            return Optional.of(new WhatsAppApiClient.Interactive("button", body,
                    new WhatsAppApiClient.Interactive.Action(buttons, null, null)));
        }
        List<WhatsAppApiClient.Interactive.Row> rows = options.stream()
                .map(option -> new WhatsAppApiClient.Interactive.Row(option.payload(), option.label()))
                .toList();
        return Optional.of(new WhatsAppApiClient.Interactive("list", body,
                new WhatsAppApiClient.Interactive.Action(null, LIST_BUTTON,
                        List.of(new WhatsAppApiClient.Interactive.Section(LIST_SECTION, rows)))));
    }

    static String body(MessageCard card) {
        return CardTextRenderer.render(new MessageCard(card.kind(), card.state(), card.title(), card.lines(),
                card.fields(), card.progress(), List.of(), card.footer(), card.language()), MessagingFormat.WHATSAPP_HTML);
    }

    static String headline(MessageCard card) {
        return CardTextRenderer.render(new MessageCard(card.kind(), card.state(), card.title(), List.of(),
                List.of(), Optional.empty(), List.of(), Optional.empty(), card.language()), MessagingFormat.WHATSAPP_HTML);
    }

    static boolean isFinal(CardState state) {
        return state == CardState.DONE || state == CardState.FAILED;
    }
}

package dev.omatheusmesmo.qlawkus.messaging.discord;

import java.util.List;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.approval.ApprovalCallbacks;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import discord4j.discordjson.json.ComponentData;

/**
 * The Approve and Deny buttons of an approval prompt, and what a press of one means. A press is never a
 * decision by itself: it becomes the typed {@code /approve} or {@code /deny} command from the user who
 * pressed it, and only a user on the messaging allowlist gets that far.
 */
final class DiscordApprovalButtons {

    static final int ACTION_ROW = 1;
    static final int BUTTON = 2;
    private static final int STYLE_SECONDARY = 2;
    private static final int STYLE_SUCCESS = 3;
    private static final int STYLE_DANGER = 4;

    enum Outcome {
        /** Not a button this feature created (or a forged payload): nothing to do. */
        IGNORE,
        /** A well-formed press by someone who is not on the allowlist: refused, the buttons stay. */
        REJECT,
        /** A well-formed press by an allowlisted user: run the command. */
        DECIDE
    }

    record Press(Outcome outcome, MessagingMessage command) {
    }

    private DiscordApprovalButtons() {
    }

    static ComponentData componentRow(List<CardAction> actions) {
        return ComponentData.builder()
                .type(ACTION_ROW)
                .components(actions.stream().map(DiscordApprovalButtons::button).toList())
                .build();
    }

    private static ComponentData button(CardAction action) {
        return ComponentData.builder()
                .type(BUTTON)
                .style(style(action.tone()))
                .label(action.label())
                .customId(action.payload())
                .build();
    }

    private static int style(CardTone tone) {
        return switch (tone) {
            case POSITIVE -> STYLE_SUCCESS;
            case NEGATIVE -> STYLE_DANGER;
            case NEUTRAL -> STYLE_SECONDARY;
        };
    }

    static Press classify(String customId, String channelId, String userId, MessagingAuthService auth) {
        Optional<MessagingMessage> command = ApprovalCallbacks.toCommand("discord", channelId, userId, customId);
        if (command.isEmpty()) {
            return new Press(Outcome.IGNORE, null);
        }
        if (!auth.isAuthorized(command.get())) {
            return new Press(Outcome.REJECT, null);
        }
        return new Press(Outcome.DECIDE, command.get());
    }
}

package dev.omatheusmesmo.qlawkus.messaging.discord;

import java.util.Optional;

import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;
import dev.omatheusmesmo.qlawkus.messaging.session.SessionCallbacks;

/** Classifies session keyboard presses as allowlisted text commands. */
final class DiscordSessionButtons {

    private DiscordSessionButtons() {
    }

    static DiscordApprovalButtons.Press classify(String customId, String channelId, String userId,
            MessagingAuthService auth) {
        Optional<MessagingMessage> command = SessionCallbacks.toCommand("discord", channelId, userId, customId);
        if (command.isEmpty()) {
            return new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.IGNORE, null);
        }
        if (!auth.isAuthorized(command.get())) {
            return new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.REJECT, null);
        }
        return new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.DECIDE, command.get());
    }
}

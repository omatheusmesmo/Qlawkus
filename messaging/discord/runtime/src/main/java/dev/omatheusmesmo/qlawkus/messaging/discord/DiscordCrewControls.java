package dev.omatheusmesmo.qlawkus.messaging.discord;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.CrewLiveCardEvent;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.auth.MessagingAuthService;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Status and Cancel crew buttons of a running crew's card, which only Discord draws, so no other platform
 * shows a button it cannot answer. A press is never an action by itself: it becomes a fixed owner turn naming
 * the crew, from the user who pressed it, and only a user on the messaging allowlist gets that far. A settled
 * crew's card is drawn without them, so the edit that settles it removes the buttons.
 */
final class DiscordCrewControls {

    private static final String PREFIX = "qcrew:";
    private static final Pattern PAYLOAD = Pattern.compile("qcrew:(status|cancel):([A-Za-z0-9-]{1,64})");
    private static final String STATUS_TURN =
            "What is the status of crew %s? Use your crewStatus tool and report briefly.";
    private static final String CANCEL_TURN = "Cancel crew %s. Use your cancelCrew tool and confirm in one line.";

    private DiscordCrewControls() {
    }

    static MessageCard withControls(MessageCard card, String crewId, CrewLiveCardEvent.Phase phase) {
        if (phase == CrewLiveCardEvent.Phase.SETTLED || !PAYLOAD.matcher(PREFIX + "status:" + crewId).matches()) {
            return card;
        }
        MessageCard.Builder controlled = MessageCard.builder(card.kind(), card.state(), card.title());
        card.lines().forEach(controlled::line);
        card.fields().forEach(field -> field.mark().ifPresentOrElse(
                mark -> controlled.field(mark, field.label(), field.value()),
                () -> controlled.field(field.label(), field.value())));
        card.progress().ifPresent(progress -> controlled.progress(progress.done(), progress.total()));
        card.footer().ifPresent(controlled::footer);
        return controlled
                .action(new CardAction("Status", PREFIX + "status:" + crewId, "", CardTone.NEUTRAL))
                .action(new CardAction("Cancel crew", PREFIX + "cancel:" + crewId, "", CardTone.NEGATIVE))
                .build();
    }

    static DiscordApprovalButtons.Press classify(String customId, String channelId, String userId,
            MessagingAuthService auth) {
        Matcher matched = customId == null ? null : PAYLOAD.matcher(customId);
        if (matched == null || !matched.matches()) {
            return new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.IGNORE, null);
        }
        String turn = String.format("status".equals(matched.group(1)) ? STATUS_TURN : CANCEL_TURN, matched.group(2));
        MessagingMessage command = MessagingMessage.text("discord", channelId, userId, turn);
        if (!auth.isAuthorized(command)) {
            return new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.REJECT, null);
        }
        return new DiscordApprovalButtons.Press(DiscordApprovalButtons.Outcome.DECIDE, command);
    }
}

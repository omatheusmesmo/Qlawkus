package dev.omatheusmesmo.qlawkus.messaging.discord;

import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.messaging.card.CardDeliveryTarget;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.Optional;

/**
 * Sends the detailed crew finish card into the crew thread when one exists, instead of the parent channel.
 */
@ApplicationScoped
public class DiscordCrewCardDeliveryTarget implements CardDeliveryTarget {

    private static final String FINISH_FOOTER_PREFIX = "Crew id: ";

    private final DiscordCrewSessions sessions;

    @Inject
    DiscordCrewCardDeliveryTarget(DiscordCrewSessions sessions) {
        this.sessions = sessions;
    }

    @Override
    public String targetChatId(String providerId, String chatId, MessageCard card) {
        if (!"discord".equals(providerId) || card.kind() != CardKind.CREW) {
            return chatId;
        }
        return crewIdFromFooter(card.footer().orElse(""))
                .flatMap(sessions::threadId)
                .orElse(chatId);
    }

    static Optional<String> crewIdFromFooter(String footer) {
        if (!footer.startsWith(FINISH_FOOTER_PREFIX)) {
            return Optional.empty();
        }
        String rest = footer.substring(FINISH_FOOTER_PREFIX.length()).stripLeading();
        int end = rest.length();
        int dot = rest.indexOf('.');
        int space = rest.indexOf(' ');
        if (dot >= 0) {
            end = Math.min(end, dot);
        }
        if (space >= 0) {
            end = Math.min(end, space);
        }
        String id = rest.substring(0, end).strip();
        return id.isEmpty() ? Optional.empty() : Optional.of(id);
    }
}

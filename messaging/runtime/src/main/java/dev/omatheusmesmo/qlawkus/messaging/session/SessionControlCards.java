package dev.omatheusmesmo.qlawkus.messaging.session;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionKind;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.store.SessionStore;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Native cards for the {@code /sessions} overview where the channel supports buttons. */
@ApplicationScoped
public class SessionControlCards {

    private final SessionStore store;

    @Inject
    public SessionControlCards(SessionStore store) {
        this.store = store;
    }

    public List<MessageCard> overview(MessagingMessage message) {
        List<Session> sessions = store.list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED).stream()
                .filter(session -> session.kind() != SessionKind.CREW
                        && session.kind() != SessionKind.SYSTEM
                        && session.kind() != SessionKind.MAIN)
                .toList();
        if (sessions.isEmpty()) {
            return List.of(MessageCard.builder(CardKind.NOTICE, CardState.WAITING, "Sessions")
                    .line(new OwnedText("No recorded sessions yet. Send /new [title] to start one."))
                    .build());
        }
        List<MessageCard> cards = new ArrayList<>();
        int index = 1;
        for (Session session : sessions) {
            Optional<String> resumePayload = SessionCallbacks.resumePayload(session.id());
            if (resumePayload.isEmpty()) {
                continue;
            }
            String title = session.title() == null ? session.id() : session.title();
            String body = index + ". " + title + " (" + session.status().name().toLowerCase(Locale.ROOT) + ")";
            cards.add(MessageCard.builder(CardKind.NOTICE, CardState.WAITING, "Session " + index)
                    .line(new OwnedText(body))
                    .action(new CardAction("Resume", resumePayload.get(),
                            "/resume " + session.id(), CardTone.POSITIVE))
                    .build());
            index++;
        }
        return cards;
    }
}

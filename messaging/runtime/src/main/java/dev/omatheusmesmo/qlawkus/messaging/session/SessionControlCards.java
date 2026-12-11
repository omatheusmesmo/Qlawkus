package dev.omatheusmesmo.qlawkus.messaging.session;

import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.messaging.ChannelCapabilities;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.messaging.ProviderRegistry;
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
    private final ProviderRegistry providers;

    @Inject
    public SessionControlCards(SessionStore store, ProviderRegistry providers) {
        this.store = store;
        this.providers = providers;
    }

    public List<MessageCard> overview(MessagingMessage message) {
        List<Session> sessions = openSessions();
        if (sessions.isEmpty()) {
            return List.of(MessageCard.builder(CardKind.NOTICE, CardState.WAITING, "Sessions")
                    .line(new OwnedText("No recorded sessions yet. Send /new [title] to start one."))
                    .build());
        }
        int rowLimit = providers.capabilitiesOf(message.providerId()).maxInteractiveRows();
        if (rowLimit > 0) {
            return packedOverview(sessions, rowLimit);
        }
        return oneCardPerSession(sessions);
    }

    private List<MessageCard> packedOverview(List<Session> sessions, int rowLimit) {
        int resumeSlots = Math.max(1, rowLimit - 1);
        List<Session> shown = sessions.size() <= resumeSlots ? sessions : sessions.subList(0, resumeSlots);
        MessageCard.Builder builder = MessageCard.builder(CardKind.NOTICE, CardState.WAITING, "Sessions")
                .line(new OwnedText("Tap a session to resume it here."));
        int index = 1;
        for (Session session : shown) {
            appendResumeAction(builder, session, index++);
        }
        if (sessions.size() > resumeSlots) {
            builder.action(new CardAction("More sessions", SessionCallbacks.moreSessionsPayload(),
                    "/sessions all", CardTone.NEUTRAL));
            List<MessageCard> cards = new ArrayList<>();
            cards.add(builder.build());
            cards.add(textFallbackCard(sessions.subList(resumeSlots, sessions.size()), resumeSlots + 1));
            return cards;
        }
        return List.of(builder.build());
    }

    private static MessageCard textFallbackCard(List<Session> rest, int startIndex) {
        StringBuilder text = new StringBuilder("More sessions:\n");
        int index = startIndex;
        for (Session session : rest) {
            text.append(index++).append(". ").append(label(session)).append('\n');
        }
        return MessageCard.builder(CardKind.NOTICE, CardState.WAITING, "Sessions")
                .line(new OwnedText(text.toString().strip()))
                .build();
    }

    private List<MessageCard> oneCardPerSession(List<Session> sessions) {
        List<MessageCard> cards = new ArrayList<>();
        int index = 1;
        for (Session session : sessions) {
            Optional<String> resumePayload = SessionCallbacks.resumePayload(session.id());
            if (resumePayload.isEmpty()) {
                continue;
            }
            String title = label(session);
            String body = index + ". " + title + " (" + session.status().name().toLowerCase(Locale.ROOT) + ")";
            cards.add(MessageCard.builder(CardKind.NOTICE, CardState.WAITING, "Session " + index)
                    .line(new OwnedText(body))
                    .action(new CardAction("Resume", resumePayload.get(), "/resume " + session.id(),
                            CardTone.POSITIVE))
                    .build());
            index++;
        }
        return cards;
    }

    private static void appendResumeAction(MessageCard.Builder builder, Session session, int index) {
        SessionCallbacks.resumePayload(session.id()).ifPresent(payload -> builder.action(
                new CardAction(index + ". " + label(session), payload, "/resume " + session.id(), CardTone.POSITIVE)));
    }

    private List<Session> openSessions() {
        return store.list(SessionStatus.ACTIVE, SessionStatus.SUSPENDED).stream()
                .filter(session -> session.kind() != SessionKind.CREW
                        && session.kind() != SessionKind.SYSTEM
                        && session.kind() != SessionKind.MAIN)
                .toList();
    }

    private static String label(Session session) {
        return session.title() == null ? session.id() : session.title();
    }
}

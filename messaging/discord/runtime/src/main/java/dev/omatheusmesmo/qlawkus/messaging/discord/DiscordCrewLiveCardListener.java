package dev.omatheusmesmo.qlawkus.messaging.discord;

import java.time.Duration;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CrewLiveCardEvent;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.Uni;

/**
 * Draws live crew cards on Discord: a kumquat-accented card in the channel and a thread for worker updates in
 * guild channels; in direct messages the card is edited in place.
 */
@ApplicationScoped
public class DiscordCrewLiveCardListener {

    private static final Duration CARD_WAIT = Duration.ofSeconds(30);

    private final DiscordProviderAdapter adapter;
    private final DiscordCrewSessions sessions;
    private final DiscordPresence presence;

    @Inject
    DiscordCrewLiveCardListener(DiscordProviderAdapter adapter, DiscordCrewSessions sessions,
            DiscordPresence presence) {
        this.adapter = adapter;
        this.sessions = sessions;
        this.presence = presence;
    }

    void onCrewLiveCard(@ObservesAsync CrewLiveCardEvent event) {
        if (!"discord".equals(event.providerId()) || event.channelCard().kind() != CardKind.CREW) {
            return;
        }
        if (!adapter.isConnected()) {
            return;
        }
        try {
            switch (event.phase()) {
                case STARTED -> started(event);
                case PROGRESS -> progress(event);
                case SETTLED -> settled(event);
            }
        } catch (RuntimeException failure) {
            Log.warnf("Discord: live crew card failed crew=%s error=%s", event.crewId(),
                    failure.getClass().getSimpleName());
        }
    }

    private void started(CrewLiveCardEvent event) {
        Optional<String> existing = sessions.cardMessageId(event.crewId());
        Uni<Optional<String>> delivery = existing
                .map(messageRef -> adapter.updateCard(event.chatId(), messageRef, card(event)))
                .orElseGet(() -> adapter.sendCard(event.chatId(), card(event)));
        Optional<String> messageRef = delivery.await().atMost(CARD_WAIT);
        messageRef.ifPresent(ref -> {
            sessions.remember(event.crewId(),
                    new DiscordCrewSessions.CrewPlace(event.chatId(), ref, Optional.empty()));
            if (adapter.isGuildChannel(event.chatId())) {
                event.threadLine().ifPresent(line -> adapter.connectedGateway().ifPresent(gateway -> sessions
                        .attachThread(gateway, event.chatId(), ref, crewTitle(event), event.crewId(), line)));
            }
        });
        trackProgress(event);
    }

    private void progress(CrewLiveCardEvent event) {
        sessions.cardMessageId(event.crewId())
                .ifPresent(messageRef -> adapter.updateCard(event.chatId(), messageRef, card(event)).await().atMost(CARD_WAIT));
        event.threadLine().ifPresent(line -> adapter.connectedGateway()
                .ifPresent(gateway -> sessions.sendThreadLine(gateway, event.crewId(), line)));
        trackProgress(event);
    }

    private void settled(CrewLiveCardEvent event) {
        sessions.cardMessageId(event.crewId())
                .ifPresent(messageRef -> adapter.updateCard(event.chatId(), messageRef, card(event)).await().atMost(CARD_WAIT));
        event.threadLine().ifPresent(line -> adapter.connectedGateway()
                .ifPresent(gateway -> sessions.sendThreadLine(gateway, event.crewId(), line)));
        adapter.connectedGateway().ifPresent(gateway -> sessions.archive(gateway, event.crewId()));
        presence.crewSettled(event.crewId());
    }

    private static MessageCard card(CrewLiveCardEvent event) {
        return DiscordCrewControls.withControls(event.channelCard(), event.crewId(), event.phase());
    }

    private void trackProgress(CrewLiveCardEvent event) {
        event.channelCard().progress()
                .ifPresent(progress -> presence.crewProgress(event.crewId(), progress.done(), progress.total()));
    }

    private static String crewTitle(CrewLiveCardEvent event) {
        if (!event.channelCard().lines().isEmpty()) {
            return event.channelCard().lines().get(0).value();
        }
        return event.channelCard().title();
    }
}

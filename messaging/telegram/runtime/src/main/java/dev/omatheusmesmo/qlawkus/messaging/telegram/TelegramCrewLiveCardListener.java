package dev.omatheusmesmo.qlawkus.messaging.telegram;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CrewLiveCardEvent;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import io.quarkus.logging.Log;

/**
 * Draws a crew on Telegram as one message that is edited in place while its workers settle, instead of a stream
 * of notices. The message id of each running crew is kept in memory only: after a restart the crew's card is no
 * longer edited, and the finished notice still arrives as its own message.
 */
@ApplicationScoped
public class TelegramCrewLiveCardListener {

    private static final String PROVIDER = "telegram";
    private static final Duration CARD_WAIT = Duration.ofSeconds(30);

    private final TelegramProviderAdapter adapter;
    private final Map<String, Placed> cardByCrew = new ConcurrentHashMap<>();

    @Inject
    TelegramCrewLiveCardListener(TelegramProviderAdapter adapter) {
        this.adapter = adapter;
    }

    void onCrewLiveCard(@ObservesAsync CrewLiveCardEvent event) {
        if (!PROVIDER.equals(event.providerId()) || event.channelCard().kind() != CardKind.CREW) {
            return;
        }
        try {
            switch (event.phase()) {
                case STARTED -> started(event);
                case PROGRESS -> edit(event);
                case SETTLED -> {
                    edit(event);
                    cardByCrew.remove(event.crewId());
                }
            }
        } catch (RuntimeException failure) {
            Log.warnf("Telegram: live crew card failed crew=%s error=%s", event.crewId(),
                    failure.getClass().getSimpleName());
        }
    }

    private void started(CrewLiveCardEvent event) {
        MessageCard card = event.channelCard();
        adapter.sendCard(event.chatId(), card).await().atMost(CARD_WAIT)
                .ifPresent(ref -> cardByCrew.put(event.crewId(), new Placed(ref, card)));
    }

    private void edit(CrewLiveCardEvent event) {
        Placed placed = cardByCrew.get(event.crewId());
        if (placed == null || placed.card().equals(event.channelCard())) {
            return;
        }
        Optional<String> current = adapter.updateCard(event.chatId(), placed.ref(), event.channelCard()).await()
                .atMost(CARD_WAIT);
        current.ifPresent(moved -> cardByCrew.put(event.crewId(), new Placed(moved, event.channelCard())));
    }

    private record Placed(String ref, MessageCard card) {
    }
}

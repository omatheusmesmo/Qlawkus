package dev.omatheusmesmo.qlawkus.approval;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.card.MessageCard;

/**
 * Keeps the prompts of requests held in one turn until that turn is over, then offers them together: a request on
 * its own gets the card it always had, two or more get one batch card that decides them all. A request raised with
 * no open turn for its conversation is offered at once. Nothing is lost when a turn ends badly, because the
 * hand-over is registered on the turn itself and runs whatever its outcome; a turn that closes while a prompt is
 * being added is refused the registration, so that prompt is offered at once instead of waiting for a close that
 * already happened.
 */
final class HeldPrompts {

    /** The most requests one batch card carries; a longer run is split so a card stays readable. */
    static final int MAX_GROUP = 8;

    /** A request waiting to be offered, with the card and language it was built for. */
    record Held(ApprovalRequest request, MessageCard card, String language) {
    }

    private record Origin(String providerId, String chatId, String threadId) {
    }

    private final ApprovalNotifier notifier;
    private final Map<AgentTurn, List<Held>> byTurn = new IdentityHashMap<>();

    HeldPrompts(ApprovalNotifier notifier) {
        this.notifier = notifier;
    }

    /**
     * Returns {@code true} when the prompt was kept for the end of its turn, {@code false} when the caller must offer it now.
     */
    boolean hold(Held held) {
        Optional<AgentTurn> open = AgentTurn.forConversation(held.request().memoryId());
        if (open.isEmpty()) {
            return false;
        }
        AgentTurn turn = open.get();
        synchronized (byTurn) {
            List<Held> waiting = byTurn.get(turn);
            if (waiting != null) {
                waiting.add(held);
                return true;
            }
            if (!turn.afterClose(() -> offer(turn))) {
                return false;
            }
            List<Held> first = new ArrayList<>();
            first.add(held);
            byTurn.put(turn, first);
            return true;
        }
    }

    private void offer(AgentTurn turn) {
        List<Held> waiting;
        synchronized (byTurn) {
            waiting = byTurn.remove(turn);
        }
        if (waiting == null) {
            return;
        }
        Map<Origin, List<Held>> byOrigin = new LinkedHashMap<>();
        for (Held held : waiting) {
            ApprovalRequest request = held.request();
            byOrigin.computeIfAbsent(new Origin(request.providerId(), request.chatId(), request.threadId()),
                    origin -> new ArrayList<>()).add(held);
        }
        byOrigin.values().forEach(this::offerGroup);
    }

    private void offerGroup(List<Held> group) {
        for (int from = 0; from < group.size(); from += MAX_GROUP) {
            List<Held> chunk = group.subList(from, Math.min(group.size(), from + MAX_GROUP));
            if (chunk.size() == 1) {
                Held only = chunk.get(0);
                notifier.prompt(only.request(), only.card(), only.language());
                continue;
            }
            List<ApprovalRequest> requests = chunk.stream().map(Held::request).toList();
            List<MessageCard> cards = chunk.stream().map(Held::card).toList();
            String language = chunk.stream().map(Held::language).filter(Objects::nonNull).findFirst().orElse(null);
            notifier.promptBatch(requests, cards, ApprovalCards.batch(requests, cards, language), language);
        }
    }
}

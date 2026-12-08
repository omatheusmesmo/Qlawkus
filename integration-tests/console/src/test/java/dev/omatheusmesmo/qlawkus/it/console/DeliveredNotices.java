package dev.omatheusmesmo.qlawkus.it.console;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;

import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;

/** Collects what the agent asked to send to a chat, so a test can read it without a messaging provider. */
@ApplicationScoped
class DeliveredNotices {

    private final List<WorkflowResultReadyEvent> replies = new CopyOnWriteArrayList<>();
    private final List<MessageCardReadyEvent> cards = new CopyOnWriteArrayList<>();

    List<WorkflowResultReadyEvent> events() {
        return replies;
    }

    List<MessageCardReadyEvent> cards() {
        return cards;
    }

    void on(@ObservesAsync WorkflowResultReadyEvent event) {
        replies.add(event);
    }

    void onCard(@ObservesAsync MessageCardReadyEvent event) {
        cards.add(event);
    }

    static String text(MessageCardReadyEvent event) {
        MessageCard card = event.card();
        List<String> parts = new ArrayList<>();
        parts.add(card.title());
        card.lines().forEach(line -> parts.add(line.value()));
        card.fields().forEach(field -> parts.add(field.value().value()));
        card.footer().ifPresent(parts::add);
        return String.join("\n", parts);
    }
}

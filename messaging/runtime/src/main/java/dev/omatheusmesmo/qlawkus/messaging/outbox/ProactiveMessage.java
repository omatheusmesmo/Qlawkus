package dev.omatheusmesmo.qlawkus.messaging.outbox;

import java.util.Optional;
import java.util.UUID;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.MessageCard;

/**
 * A message the agent sends on its own.
 *
 * @param threadId the thread of the chat it belongs in, or null
 * @param taskId the scheduled task behind it, or null
 * @param runId the run of that task, or null
 */
public record ProactiveMessage(MessageOrigin origin, String providerId, String chatId, String threadId, Content content,
        String taskId, UUID runId) {

    public sealed interface Content {
    }

    public record Text(String text) implements Content {
    }

    public record Card(MessageCard card) implements Content {
    }

    public static ProactiveMessage card(MessageOrigin origin, String providerId, String chatId, MessageCard card) {
        return new ProactiveMessage(origin, providerId, chatId, null, new Card(card), null, null);
    }

    /** Whether it is the notice that a task failed, and not a result of the task. */
    boolean failureNotice() {
        return runId != null && content instanceof Card(MessageCard card) && card.kind() == CardKind.TASK_FAILURE;
    }

    /** The same message with the time it was made, for a reader who gets it later. */
    ProactiveMessage madeAt(String time) {
        String mark = "\uD83D\uDD51 " + time;
        Content dated = switch (content) {
            case Text(String text) -> new Text(mark + "\n\n" + text);
            case Card(MessageCard card) -> new Card(new MessageCard(card.kind(), card.state(), card.title(), card.lines(),
                    card.fields(), card.progress(), card.actions(),
                    card.footer().map(footer -> footer + " - " + mark).or(() -> Optional.of(mark)),
                    card.language()));
        };
        return new ProactiveMessage(origin, providerId, chatId, threadId, dated, taskId, runId);
    }
}

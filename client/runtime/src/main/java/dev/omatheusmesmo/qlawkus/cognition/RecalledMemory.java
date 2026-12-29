package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;

/**
 * The block active memory adds to the owner's message for one turn, and its removal before that turn is stored.
 *
 * <p>
 * quarkus-langchain4j stores the augmented user message, not the one the owner wrote, so without the cut every
 * message in the window would carry the memories recalled for it and resend them on every later turn, including
 * facts the curation has since corrected or deleted. During a turn the memory buffers its messages (the default
 * deferred flush), so the model still sees what was recalled on each call of that turn; the stores apply
 * {@link #withoutRecall} only to what they persist. A message that loses a memory learned from outside content keeps an
 * attribute that says so ({@link OutsideMarks}), for whatever is learned from that turn.
 */
public final class RecalledMemory {

    private static final String SEPARATOR = "\n\nRelevant things you remember (each item is a stored memory, with its source):\n";

    /** After the separator and not in it, so a turn an earlier release stored with its recall is still cut. */
    private static final String NEWEST_WINS = "When two of them disagree, the one with the latest stored_at is right: "
            + "answer with it, and leave stored_at and this note out of the answer.\n";

    private RecalledMemory() {
    }

    /** The prompt template of the active memory content injector. */
    public static String template() {
        return "{{userMessage}}" + SEPARATOR + NEWEST_WINS + "{{contents}}";
    }

    /** {@code messages} with the recalled block cut from each user message that carries one. */
    public static List<ChatMessage> withoutRecall(List<ChatMessage> messages) {
        return messages.stream().map(RecalledMemory::withoutRecall).toList();
    }

    private static ChatMessage withoutRecall(ChatMessage message) {
        if (!(message instanceof UserMessage user) || !user.hasSingleText()) {
            return message;
        }
        String text = user.singleText();
        int recalled = text.indexOf(SEPARATOR);
        if (recalled < 0) {
            return message;
        }
        return UserMessage.builder()
                .name(user.name())
                .addContent(TextContent.from(text.substring(0, recalled)))
                .attributes(OutsideMarks.isIn(text.substring(recalled)) ? OutsideMarks.onMessage(user.attributes())
                        : user.attributes())
                .build();
    }
}

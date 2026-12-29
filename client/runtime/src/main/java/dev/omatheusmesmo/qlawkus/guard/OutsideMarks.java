package dev.omatheusmesmo.qlawkus.guard;

import java.util.HashMap;
import java.util.Map;

import dev.langchain4j.data.message.UserMessage;

/**
 * The marks that stay with words someone else wrote after the message that brought them is gone, so what was learned from
 * them is still known to come from outside. A memory is shown to the model inside an {@link UntrustedFrame}. A skill opens
 * with a line, since it has to be followed and a frame says not to. A stored message keeps an attribute, because the
 * memories recalled for it are cut from its text.
 */
public final class OutsideMarks {

    static final String RECALLED = "qlawkus.recalled-outside";

    private static final String LEARNED = "> Learned in a conversation that had read content from outside.";
    private static final String NOTE = LEARNED + " The owner can delete this line after checking the steps.\n\n";

    private OutsideMarks() {
    }

    /** Whether the text has a block of outside content, or is a skill learned from some. */
    public static boolean isIn(String text) {
        return text != null && (UntrustedFrame.isIn(text) || text.contains(LEARNED));
    }

    /** The instructions of a skill with the line that says how it was learned, once. */
    public static String onSkill(String instructions) {
        return instructions.contains(LEARNED) ? instructions : NOTE + instructions;
    }

    /** The attributes of a message whose recalled memories, about to be cut, include one from outside. */
    public static Map<String, Object> onMessage(Map<String, Object> attributes) {
        Map<String, Object> marked = new HashMap<>(attributes);
        marked.put(RECALLED, true);
        return marked;
    }

    static boolean isOn(UserMessage message) {
        return message.attributes().containsKey(RECALLED);
    }
}

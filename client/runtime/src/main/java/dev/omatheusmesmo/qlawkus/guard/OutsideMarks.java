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

    /** The attribute of a message that lost a memory learned from outside. */
    public static final String RECALLED = "qlawkus.recalled-outside";

    private static final String LEARNED = "> Learned in a conversation that had read content from outside.";
    private static final String NOTE = LEARNED + " The owner can delete this line after checking the steps.\n\n";

    private static final String INSTALLED = "> This skill was installed, so someone else wrote its steps.";

    private static final String HANDED = "> What you are given here follows from content read from outside.";

    private OutsideMarks() {
    }

    /**
     * Whether the text has a block of outside content, is a skill learned from some or installed, or was handed on after
     * reading some.
     */
    public static boolean isIn(String text) {
        return text != null && (UntrustedFrame.isIn(text) || text.contains(LEARNED) || text.contains(INSTALLED)
                || text.contains(HANDED));
    }

    /** The instructions of a skill with the line that says how it was learned, once. */
    public static String onSkill(String instructions) {
        return instructions.contains(LEARNED) ? instructions : NOTE + instructions;
    }

    /** The instructions of an installed skill with the line that says who wrote them, once. */
    public static String onInstalled(String instructions) {
        return isOnInstalled(instructions) ? instructions : INSTALLED + "\n\n" + instructions;
    }

    /** Whether the instructions of a skill say that it was installed. */
    public static boolean isOnInstalled(String instructions) {
        return instructions.contains(INSTALLED);
    }

    /** A text another agent turn starts from, with the line that says what it follows from. */
    public static String onHandover(String text) {
        return HANDED + "\n\n" + text;
    }

    /** The text without the lines that say it was handed on, for a reader who is told so another way. */
    public static String withoutHandover(String text) {
        return text.replace(HANDED + "\n\n", "");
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

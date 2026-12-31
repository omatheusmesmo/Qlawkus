package dev.omatheusmesmo.qlawkus.skill.check;

import java.util.Optional;
import java.util.stream.IntStream;

/** Characters that change what a person sees without being seen. */
public final class HiddenCharacters {

    private static final int BYTE_ORDER_MARK = 0xFEFF;
    private static final int NON_JOINER = 0x200C;
    private static final int JOINER = 0x200D;

    private HiddenCharacters() {
    }

    /** Whether the text has a character that is not seen or that changes the order of the others. */
    public static boolean isIn(String text) {
        return IntStream.range(0, text.length()).anyMatch(index -> at(text, index).isPresent());
    }

    /** The risk of the character at {@code index}, unless it is one that ordinary text has there. */
    static Optional<SkillRisk> at(String text, int index) {
        int character = text.codePointAt(index);
        if (isDirection(character)) {
            return Optional.of(SkillRisk.TEXT_DIRECTION);
        }
        return isHidden(character) && !isOrdinary(text, index, character) ? Optional.of(SkillRisk.INVISIBLE_TEXT)
                : Optional.empty();
    }

    static boolean isHidden(int character) {
        return switch (Character.getType(character)) {
            case Character.FORMAT -> true;
            case Character.CONTROL -> !Character.isWhitespace(character);
            default -> character >= 0xE0100 && character <= 0xE01EF;
        };
    }

    private static boolean isDirection(int character) {
        return character >= 0x202A && character <= 0x202E || character >= 0x2066 && character <= 0x2069
                || character == 0x200E || character == 0x200F || character == 0x061C;
    }

    /** A byte order mark opens a file, and joiners shape emoji and several scripts, never plain Latin text. */
    private static boolean isOrdinary(String text, int index, int character) {
        return character == BYTE_ORDER_MARK && index == 0
                || (character == JOINER || character == NON_JOINER) && index > 0 && index + 1 < text.length()
                        && text.codePointBefore(index) > 127 && text.codePointAt(index + 1) > 127;
    }
}

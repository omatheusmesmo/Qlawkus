package dev.omatheusmesmo.qlawkus.text;

/** Drops a repeated last character, such as the slashes of a base URL, without a regular expression. */
public final class Trailing {

    private Trailing() {
    }

    public static String without(String text, char character) {
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == character) {
            end--;
        }
        return text.substring(0, end);
    }
}

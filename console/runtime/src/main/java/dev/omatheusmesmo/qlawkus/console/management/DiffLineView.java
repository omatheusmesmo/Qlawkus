package dev.omatheusmesmo.qlawkus.console.management;

/** One line of a unified diff hunk. {@code text} is raw so the Qute template escapes it once. */
public record DiffLineView(String kind, String marker, Integer oldLine, Integer newLine, Integer commentLine,
        String text, boolean commentable) {
}

package dev.omatheusmesmo.qlawkus.redaction;

/**
 * A half-open range {@code [start, end)} of characters in a text.
 */
public record Span(int start, int end) {

    public Span {
        if (start < 0 || end <= start) {
            throw new IllegalArgumentException("A span needs 0 <= start < end");
        }
    }

    public int length() {
        return end - start;
    }

    boolean overlaps(Span other) {
        return start < other.end && other.start < end;
    }
}

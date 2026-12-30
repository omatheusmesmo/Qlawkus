package dev.omatheusmesmo.qlawkus.store;

/**
 * Which stored facts to list. {@code page} starts at zero. {@code text} is searched for anywhere in the fact,
 * whatever the case or the accents. Without a {@code source} the transcripts are left out: they are messages, and
 * there are far more of them than facts.
 */
public record FactQuery(int page, int size, String text, String source) {

    public static final int DEFAULT_SIZE = 50;
    public static final int MAX_SIZE = 200;
    public static final int MAX_TEXT = 200;

    public FactQuery {
        if (page < 0) {
            throw new IllegalArgumentException("page must be 0 or more");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new IllegalArgumentException("size must be between 1 and " + MAX_SIZE);
        }
        if (text != null && text.length() > MAX_TEXT) {
            throw new IllegalArgumentException("text must have at most " + MAX_TEXT + " characters");
        }
        text = text == null || text.isBlank() ? null : text.strip();
        source = source == null || source.isBlank() ? null : source.strip();
    }

    public static FactQuery first() {
        return new FactQuery(0, DEFAULT_SIZE, null, null);
    }
}

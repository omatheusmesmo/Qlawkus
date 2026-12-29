package dev.omatheusmesmo.qlawkus.redaction;

import java.util.List;

/**
 * Finds one kind of sensitive value in a text. The {@link #name()} becomes the prefix of the placeholder that
 * replaces each match, for example {@code CARD} gives {@code [CARD_1]}.
 */
public interface Detector {

    String name();

    /**
     * The non-overlapping spans of {@code text} that hold a sensitive value, in order of appearance.
     */
    List<Span> find(CharSequence text);
}

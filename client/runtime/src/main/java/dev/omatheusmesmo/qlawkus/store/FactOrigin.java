package dev.omatheusmesmo.qlawkus.store;

import java.util.Locale;

/**
 * Who a fact comes from, stored in its {@code origin} metadata. It is a different axis from
 * {@link MemorySource}, which names the code path that wrote the fact: the owner stated it, the agent observed it
 * in the environment while working, or the extractor inferred it from a conversation.
 */
public enum FactOrigin {

    OWNER("owner"),
    OBSERVED("observed"),
    INFERRED("inferred");

    public static final String KEY = "origin";

    private final String value;

    FactOrigin(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    /** The origin named by {@code text}, ignoring case, or {@code fallback} when it names none of the three. */
    public static FactOrigin parse(String text, FactOrigin fallback) {
        if (text == null) {
            return fallback;
        }
        String normalized = text.strip().toLowerCase(Locale.ROOT);
        for (FactOrigin origin : values()) {
            if (origin.value.equals(normalized)) {
                return origin;
            }
        }
        return fallback;
    }
}

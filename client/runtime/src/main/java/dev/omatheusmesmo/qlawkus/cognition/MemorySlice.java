package dev.omatheusmesmo.qlawkus.cognition;

import java.util.Locale;
import java.util.Optional;

/**
 * A part of the owner's memory. A crew worker sees a slice only when the turn that started the crew shared it
 * with that worker; the owner's own conversations always see all of them.
 */
public enum MemorySlice {
    /** The owner block of the system prompt. */
    PROFILE,
    /** Long-term facts, through {@code searchMemories} and Active Memory. */
    FACTS,
    /** Past conversation transcripts, through {@code searchTranscripts}. */
    TRANSCRIPTS;

    public String word() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** The slice {@code value} names, ignoring case and surrounding blanks, or empty when it names none. */
    public static Optional<MemorySlice> parse(String value) {
        if (value == null) {
            return Optional.empty();
        }
        for (MemorySlice slice : values()) {
            if (slice.name().equalsIgnoreCase(value.strip())) {
                return Optional.of(slice);
            }
        }
        return Optional.empty();
    }
}

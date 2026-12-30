package dev.omatheusmesmo.qlawkus.feedback;

import java.util.Locale;

/** What the owner thought of a reply. */
public enum Rating {
    HELPFUL,
    NOT_HELPFUL;

    /** The name of the rating in the API. */
    public String label() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Rating of(String label) {
        for (Rating rating : values()) {
            if (rating.label().equals(label)) {
                return rating;
            }
        }
        throw new IllegalArgumentException("rating must be helpful or not_helpful.");
    }
}

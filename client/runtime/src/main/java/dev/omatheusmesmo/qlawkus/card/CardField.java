package dev.omatheusmesmo.qlawkus.card;

import java.util.Objects;
import java.util.Optional;

/**
 * A label and its value, such as {@code Tool: shell}. The label is always code-owned. A field can carry the
 * state of the thing it names (a crew worker done, running or failed), which renderers show as that state's
 * mark before the label.
 */
public record CardField(String label, CardText value, Optional<CardState> mark) {

    public CardField {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(mark, "mark");
    }

    public CardField(String label, CardText value) {
        this(label, value, Optional.empty());
    }
}

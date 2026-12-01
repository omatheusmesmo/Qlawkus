package dev.omatheusmesmo.qlawkus.card;

import java.util.Objects;

/** A label and its value, such as {@code Tool: shell}. The label is always code-owned. */
public record CardField(String label, CardText value) {

    public CardField {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(value, "value");
    }
}

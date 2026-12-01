package dev.omatheusmesmo.qlawkus.card;

import java.util.Objects;

/** Text the code wrote for this card, such as a fixed sentence or an identifier the agent generated. */
public record OwnedText(String value) implements CardText {

    public OwnedText {
        Objects.requireNonNull(value, "value");
    }
}

package dev.omatheusmesmo.qlawkus.card;

import java.util.Objects;

/**
 * Text that came from outside the code: a model reply, a tool preview, a worker's question. Every renderer
 * escapes it for the platform's markup and no platform may turn it into a link preview.
 */
public record UntrustedText(String value) implements CardText {

    public UntrustedText {
        Objects.requireNonNull(value, "value");
    }
}

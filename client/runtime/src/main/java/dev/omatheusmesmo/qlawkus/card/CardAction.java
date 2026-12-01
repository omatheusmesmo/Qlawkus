package dev.omatheusmesmo.qlawkus.card;

import java.util.Objects;

/**
 * An action the owner can take on a card. {@code payload} is what a button carries; {@code command} is the
 * message the owner types to do the same thing, which the text fallback names. An empty command leaves the
 * action out of the text.
 */
public record CardAction(String label, String payload, String command, CardTone tone) {

    public CardAction {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(command, "command");
        Objects.requireNonNull(tone, "tone");
    }
}

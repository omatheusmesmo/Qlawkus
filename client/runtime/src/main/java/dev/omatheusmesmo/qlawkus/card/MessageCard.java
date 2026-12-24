package dev.omatheusmesmo.qlawkus.card;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A system message the agent sends on its own. Every platform renders the same card: natively where it can
 * (buttons, a coloured bar) and as text otherwise. Code writes the title and labels; text that came from the
 * model or a tool is an {@link UntrustedText} line or field value and is escaped by every renderer. The language
 * is the one the card is written in, for the words a renderer adds, or empty for English.
 */
public record MessageCard(CardKind kind, CardState state, String title, List<CardText> lines,
        List<CardField> fields, Optional<CardProgress> progress, List<CardAction> actions, Optional<String> footer,
        String language) {

    public static final int MAX_LINES = 3;
    public static final int MAX_ACTIONS = 12;

    public MessageCard {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(title, "title");
        lines = List.copyOf(lines);
        fields = List.copyOf(fields);
        Objects.requireNonNull(progress, "progress");
        actions = List.copyOf(actions);
        Objects.requireNonNull(footer, "footer");
        Objects.requireNonNull(language, "language");
        if (lines.size() > MAX_LINES) {
            throw new IllegalArgumentException("A card has at most " + MAX_LINES + " lines, got " + lines.size());
        }
        if (actions.size() > MAX_ACTIONS) {
            throw new IllegalArgumentException("A card has at most " + MAX_ACTIONS + " actions, got " + actions.size());
        }
    }

    public static Builder builder(CardKind kind, CardState state, String title) {
        return new Builder(kind, state, title);
    }

    public static final class Builder {

        private final CardKind kind;
        private final CardState state;
        private final String title;
        private final List<CardText> lines = new ArrayList<>();
        private final List<CardField> fields = new ArrayList<>();
        private final List<CardAction> actions = new ArrayList<>();
        private CardProgress progress;
        private String footer;
        private String language = "";

        private Builder(CardKind kind, CardState state, String title) {
            this.kind = kind;
            this.state = state;
            this.title = title;
        }

        public Builder line(CardText line) {
            lines.add(line);
            return this;
        }

        public Builder field(String label, CardText value) {
            fields.add(new CardField(label, value));
            return this;
        }

        public Builder field(CardState mark, String label, CardText value) {
            fields.add(new CardField(label, value, Optional.of(mark)));
            return this;
        }

        public Builder progress(int done, int total) {
            progress = new CardProgress(done, total);
            return this;
        }

        public Builder action(CardAction action) {
            actions.add(action);
            return this;
        }

        public Builder footer(String footer) {
            this.footer = footer;
            return this;
        }

        /** The language the card is written in; null keeps English. */
        public Builder language(String language) {
            this.language = language == null ? "" : language;
            return this;
        }

        public MessageCard build() {
            return new MessageCard(kind, state, title, lines, fields, Optional.ofNullable(progress), actions,
                    Optional.ofNullable(footer), language);
        }
    }
}

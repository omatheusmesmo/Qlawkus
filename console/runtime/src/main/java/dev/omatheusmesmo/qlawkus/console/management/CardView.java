package dev.omatheusmesmo.qlawkus.console.management;

import java.util.List;
import java.util.Locale;

import dev.omatheusmesmo.qlawkus.brand.BrandMarks;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardText;
import dev.omatheusmesmo.qlawkus.card.MessageCard;

/**
 * View model for one {@link MessageCard} on a console page: only plain strings, so the template escapes every
 * value once and the card needs no resolvers of its own. Code-owned and untrusted text are both text here, never
 * markup. The actions are not carried: a page draws its own buttons against its own endpoints.
 */
public record CardView(String kind, String stateClass, String mark, String title, List<String> lines,
        List<FieldView> fields, String progress, String footer) {

    /** One label and value of a card, with the mark of the state it names or an empty string. */
    public record FieldView(String mark, String label, String value) {
    }

    public static CardView from(MessageCard card) {
        return new CardView(
                card.kind().name().toLowerCase(Locale.ROOT).replace('_', '-'),
                stateClass(card.state()),
                BrandMarks.of(card.state()),
                card.title(),
                card.lines().stream().map(CardText::value).toList(),
                card.fields().stream().map(field -> new FieldView(
                        field.mark().map(BrandMarks::of).orElse(""), field.label(), field.value().value())).toList(),
                card.progress().map(progress -> BrandMarks.progress(progress.done(), progress.total()))
                        .filter(bar -> !bar.isEmpty()).orElse(null),
                card.footer().orElse(null));
    }

    private static String stateClass(CardState state) {
        return state.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}

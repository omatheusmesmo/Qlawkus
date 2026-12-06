package dev.omatheusmesmo.qlawkus.console.crews;

import dev.omatheusmesmo.qlawkus.console.management.TimeLabel;
import java.util.List;

/**
 * One question raised by a worker. Both {@code question} and {@code answer} are untrusted or owner plain text
 * kept raw for Qute to HTML-escape.
 *
 * @param id       question identifier
 * @param question plain-text question body
 * @param options  selectable option buttons when present
 * @param state    display state label
 * @param tone     pill tone ({@code warn}, {@code ok}, {@code err}, or empty)
 * @param answer   recorded answer text when answered, or empty
 * @param asked    when the question was asked
 * @param answered when the question was settled, or null while pending
 */
public record QuestionView(String id, String question, List<QuestionOptionView> options, String state, String tone,
        String answer, TimeLabel asked, TimeLabel answered) {

    public QuestionView {
        options = options == null ? List.of() : List.copyOf(options);
    }
}

package dev.omatheusmesmo.qlawkus.cognition;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.FactsConfig;

/**
 * Tells whether a statement is about the state of the environment right now (a tool not authenticated, a
 * build failing) rather than a durable fact about the owner. A statement counts as transient when a subject
 * word (a tool, credential, service or build) is followed within a few words by a form of "to be" or "to
 * have", optionally with "not", "currently", "still" or "now", and then by a state word. Both lists come from
 * {@link FactsConfig}, so an owner can widen or narrow them, and an empty list turns the check off.
 *
 * <p>
 * It is a backstop for the extractor prompt and the remember tool's own instructions, not a classifier: a
 * statement such as "User works with Docker and is available on weekdays" matches too, and the remember tool
 * says why it refused so the model can restate it.
 */
@ApplicationScoped
public class TransientStateGuard {

    private static final String LINKING = "(?:is|are|was|were|has|have|had|isn't|aren't)";
    private static final String MODIFIERS = "(?:\\s+(?:not|currently|still|now|been|no\\s+longer))*";

    private final Pattern pattern;

    @Inject
    public TransientStateGuard(FactsConfig config) {
        this(config.transientSubjects(), config.transientStates());
    }

    TransientStateGuard(List<String> subjects, List<String> states) {
        this.pattern = subjects.isEmpty() || states.isEmpty() ? null : compile(subjects, states);
    }

    static TransientStateGuard withDefaults() {
        return new TransientStateGuard(split(FactsConfig.DEFAULT_SUBJECTS), split(FactsConfig.DEFAULT_STATES));
    }

    /** Whether {@code statement} says something about the environment at the moment rather than about the owner. */
    public boolean isTransient(String statement) {
        return pattern != null && statement != null && pattern.matcher(statement).find();
    }

    private static Pattern compile(List<String> subjects, List<String> states) {
        String regex = "\\b" + alternation(subjects) + "\\b(?:\\s+[^\\s.;]+){0,3}?\\s+" + LINKING + MODIFIERS
                + "\\s+" + alternation(states) + "\\b";
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
    }

    private static String alternation(List<String> words) {
        return words.stream()
                .map(String::strip)
                .filter(word -> !word.isEmpty())
                .map(Pattern::quote)
                .collect(Collectors.joining("|", "(?:", ")"));
    }

    private static List<String> split(String csv) {
        return Arrays.asList(csv.split(","));
    }
}

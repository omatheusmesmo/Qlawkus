package dev.omatheusmesmo.qlawkus.redaction;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Replaces sensitive values with placeholders such as {@code [CARD_1]}. The same value always gets the same
 * placeholder for the life of the session, so a conversation stays readable after redaction. Detectors run
 * under a time budget: a pattern that backtracks catastrophically ends in a {@link RedactionTimeoutException}
 * instead of hanging the caller.
 *
 * <p>
 * A session is not thread-safe.
 */
public final class RedactionSession {

    public static final Duration DEFAULT_BUDGET = Duration.ofMillis(500);

    private static final Comparator<Match> EARLIEST_THEN_LONGEST = Comparator
            .comparingInt((Match match) -> match.span().start())
            .thenComparing(match -> match.span().length(), Comparator.reverseOrder());

    private final List<Detector> detectors;

    private final Duration budget;

    private final Map<String, String> placeholders = new HashMap<>();

    private final Map<String, Integer> counters = new HashMap<>();

    public RedactionSession(List<Detector> detectors) {
        this(detectors, DEFAULT_BUDGET);
    }

    public RedactionSession(List<Detector> detectors, Duration budget) {
        if (detectors == null || detectors.isEmpty()) {
            throw new IllegalArgumentException("A redaction session needs at least one detector");
        }
        if (budget == null || budget.isZero() || budget.isNegative()) {
            throw new IllegalArgumentException("The time budget must be positive");
        }
        this.detectors = List.copyOf(detectors);
        this.budget = budget;
    }

    public String redact(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        List<Match> matches = keepNonOverlapping(findAll(text));
        if (matches.isEmpty()) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        int cursor = 0;
        for (Match match : matches) {
            out.append(text, cursor, match.span().start());
            out.append(placeholderFor(match.detectorName(), text.substring(match.span().start(), match.span().end())));
            cursor = match.span().end();
        }
        return out.append(text, cursor, text.length()).toString();
    }

    private List<Match> findAll(String text) {
        List<Match> matches = new ArrayList<>();
        for (Detector detector : detectors) {
            long budgetMillis = budget.toMillis();
            CharSequence guarded = new DeadlineCharSequence(text, System.nanoTime() + budget.toNanos(),
                    detector.name(), budgetMillis);
            try {
                for (Span span : detector.find(guarded)) {
                    matches.add(new Match(detector.name(), span));
                }
            } catch (StackOverflowError e) {
                throw new RedactionTimeoutException(detector.name());
            }
        }
        return matches;
    }

    private static List<Match> keepNonOverlapping(List<Match> matches) {
        List<Match> sorted = new ArrayList<>(matches);
        sorted.sort(EARLIEST_THEN_LONGEST);
        List<Match> kept = new ArrayList<>();
        for (Match match : sorted) {
            if (kept.isEmpty() || !kept.getLast().span().overlaps(match.span())) {
                kept.add(match);
            } else if (match.span().end() > kept.getLast().span().end()) {
                Match first = kept.removeLast();
                kept.add(new Match(first.detectorName(), new Span(first.span().start(), match.span().end())));
            }
        }
        return kept;
    }

    private String placeholderFor(String detectorName, String value) {
        return placeholders.computeIfAbsent(detectorName + '\u0000' + value,
                key -> "[" + detectorName + "_" + counters.merge(detectorName, 1, Integer::sum) + "]");
    }

    private record Match(String detectorName, Span span) {
    }

    private static final class DeadlineCharSequence implements CharSequence {

        private static final int CHECK_EVERY = 256;

        private final CharSequence delegate;

        private final long deadlineNanos;

        private final String detectorName;

        private final long budgetMillis;

        private int reads;

        DeadlineCharSequence(CharSequence delegate, long deadlineNanos, String detectorName, long budgetMillis) {
            this.delegate = delegate;
            this.deadlineNanos = deadlineNanos;
            this.detectorName = detectorName;
            this.budgetMillis = budgetMillis;
        }

        @Override
        public char charAt(int index) {
            if (++reads % CHECK_EVERY == 0 && System.nanoTime() - deadlineNanos > 0) {
                throw new RedactionTimeoutException(detectorName, budgetMillis);
            }
            return delegate.charAt(index);
        }

        @Override
        public int length() {
            return delegate.length();
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return new DeadlineCharSequence(delegate.subSequence(start, end), deadlineNanos, detectorName, budgetMillis);
        }

        @Override
        public String toString() {
            return delegate.toString();
        }
    }
}

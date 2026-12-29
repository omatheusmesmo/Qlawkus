package dev.omatheusmesmo.qlawkus.redaction;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BinaryOperator;

/**
 * Replaces sensitive values with placeholders in the texts of one request. The detectors share one time budget, counted
 * from the first text, however many texts there are: a pattern that backtracks catastrophically ends in a
 * {@link RedactionTimeoutException} instead of hanging the caller.
 *
 * <p>
 * A session is not thread-safe.
 */
public final class RedactionSession {

    private static final Comparator<Match> EARLIEST_THEN_LONGEST = Comparator
            .comparingInt((Match match) -> match.span().start())
            .thenComparing(match -> match.span().length(), Comparator.reverseOrder());

    private final List<Detector> detectors;

    private final Duration budget;

    private final BinaryOperator<String> placeholder;

    private final Map<String, String> originals = new HashMap<>();

    private final Map<String, Integer> replaced = new TreeMap<>();

    private long deadlineNanos;

    private boolean started;

    /** @param placeholder gives the placeholder for the name of a detector and the value it found */
    public RedactionSession(List<Detector> detectors, Duration budget, BinaryOperator<String> placeholder) {
        if (detectors == null || detectors.isEmpty()) {
            throw new IllegalArgumentException("A redaction session needs at least one detector");
        }
        if (budget == null || budget.isZero() || budget.isNegative()) {
            throw new IllegalArgumentException("The time budget must be positive");
        }
        this.detectors = List.copyOf(detectors);
        this.budget = budget;
        this.placeholder = placeholder;
    }

    /** How many values each detector had replaced, by the name of the detector. */
    public Map<String, Integer> replaced() {
        return Collections.unmodifiableMap(replaced);
    }

    /** The value behind each placeholder. One that stands for two different values is left out. */
    Map<String, String> originals() {
        Map<String, String> known = new HashMap<>(originals);
        known.values().removeIf(String::isEmpty);
        return known;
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
        if (!started) {
            started = true;
            deadlineNanos = System.nanoTime() + budget.toNanos();
        }
        List<Match> matches = new ArrayList<>();
        for (Detector detector : detectors) {
            CharSequence guarded = new DeadlineCharSequence(text, deadlineNanos, detector.name(), budget.toMillis());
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
        String replacement = placeholder.apply(detectorName, value);
        originals.merge(replacement, value, (known, other) -> known.equals(other) ? known : "");
        replaced.merge(detectorName, 1, Integer::sum);
        return replacement;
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

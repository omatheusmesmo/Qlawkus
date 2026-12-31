package dev.omatheusmesmo.qlawkus.cognition;

import java.text.Normalizer;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.ToLongFunction;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import dev.langchain4j.data.segment.TextSegment;

/**
 * Chooses facts for a question with no vectors: the ones that share its rarest words, then the newest.
 *
 * <p>
 * A word weighs more the fewer facts have it, so the words every sentence has ("the", "user", "que") need no list per
 * language. The words are never enough on their own, since the question and the fact may be in different languages, so
 * half of the choice is left to the newest facts.
 */
final class FactsByWords {

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern BETWEEN_WORDS = Pattern.compile("[^\\p{L}\\p{N}]+");

    /** In how many facts a word can be and still tell them apart, in a small memory. */
    private static final int FEW = 2;

    private FactsByWords() {
    }

    static List<TextSegment> choose(String question, List<TextSegment> newestFirst, int limit) {
        Set<String> asked = words(question);
        List<Match> matches = newestFirst.stream().map(fact -> new Match(fact, shared(asked, fact))).toList();
        Map<String, Long> factsWith = matches.stream().flatMap(match -> match.shared().stream())
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        Comparator<Match> rarest = Comparator.comparingDouble(match -> match.shared().stream()
                .mapToDouble(word -> Math.log((double) newestFirst.size() / factsWith.get(word))).sum());

        Stream<TextSegment> byWords = matches.stream().filter(match -> !match.shared().isEmpty())
                .sorted(rarest.reversed()).limit((limit + 1) / 2).map(Match::fact);
        return Stream.concat(byWords, newestFirst.stream()).distinct().limit(limit).toList();
    }

    /**
     * The {@code candidates} that share with the question a word that few of {@code all} facts have, the rarest first.
     * Without such a word nothing is chosen, unlike in {@link #choose}: here the closest facts were found already.
     */
    static List<TextSegment> telling(String question, List<TextSegment> candidates, List<TextSegment> all, int limit) {
        Set<String> asked = words(question);
        Map<String, Long> factsWith = all.stream().flatMap(fact -> shared(asked, fact).stream())
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        long few = Math.max(FEW, all.size() / 20);
        ToLongFunction<Match> rarest = match -> match.shared().stream().mapToLong(word -> factsWith.getOrDefault(word, 0L))
                .min().orElse(Long.MAX_VALUE);
        return candidates.stream().map(fact -> new Match(fact, shared(asked, fact)))
                .filter(match -> rarest.applyAsLong(match) <= few)
                .sorted(Comparator.comparingLong(rarest)).limit(limit).map(Match::fact).toList();
    }

    private static Set<String> shared(Set<String> asked, TextSegment fact) {
        Set<String> words = words(fact.text());
        words.retainAll(asked);
        return words;
    }

    private static Set<String> words(String text) {
        String plain = MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("").toLowerCase(Locale.ROOT);
        return BETWEEN_WORDS.splitAsStream(plain).filter(word -> !word.isEmpty()).collect(Collectors.toSet());
    }

    private record Match(TextSegment fact, Set<String> shared) {
    }
}
